#!/usr/bin/env python3
"""Real HTTP concurrency checks; database fault injection is isolated-only."""
import argparse
import concurrent.futures
import datetime as dt
import ipaddress
import json
import threading
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path


class Verification:
    def __init__(self, base_url, sql=None, lock_probe=None):
        self.base = base_url
        self.sql = sql
        self.lock_probe = lock_probe
        self.checks = []
        self.accounts = {}
        self.items = []
        self.owner = None

    def api(self, method, path, body=None, actor=None):
        headers = {"Content-Type": "application/json", "Connection": "close"}
        if actor:
            headers["Authorization"] = "Bearer " + actor["token"]
        data = None if body is None else json.dumps(body).encode("utf-8")
        request = urllib.request.Request(self.base + path, data, headers, method=method)
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            response = opener.open(request, timeout=30)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            status = response.code
            envelope = json.loads(response.read())
        return status, envelope

    def ok(self, method, path, body=None, actor=None):
        status, envelope = self.api(method, path, body, actor)
        if status != 200 or envelope.get("code") != 0:
            raise AssertionError(f"{method} {path.split('?')[0]}: HTTP {status}, code={envelope.get('code')}")
        return envelope.get("data")

    def check(self, condition, name):
        if not condition:
            raise AssertionError(name)

    def account(self, label):
        account = self.ok("POST", "auth/register", {
            "username": "v3" + uuid.uuid4().hex[:14], "password": uuid.uuid4().hex,
            "nickname": "【测试】第三周" + label, "contact": "【测试】并发验收",
        })
        self.accounts[account["user"]["id"]] = account
        return account

    def item(self):
        item = self.ok("POST", "items", {
            "title": "【测试】第三周并发-" + uuid.uuid4().hex[:10], "category": "CAMPING",
            "description": "隔离验证" if self.sql else "真实HTTP并发验收",
            "pickupLat": 30.5123456, "pickupLng": 114.4123456, "pickupLabel": "【测试】交接点",
        }, self.owner)
        self.items.append(item["id"])
        return item["id"]

    def application(self, item, key=None):
        return {"itemId": item, "requestId": key or uuid.uuid4().hex,
                "dueAt": (dt.datetime.now(dt.timezone.utc) + dt.timedelta(days=3)).isoformat(),
                "note": "【测试】第三周并发"}

    def borrow(self, item, actor):
        return self.ok("POST", "borrows", self.application(item), actor)["id"]

    def action(self, order, action, actor):
        return self.ok("POST", f"borrows/{order}/{action}", None, actor)

    def logs(self, order):
        return self.ok("GET", f"borrows/{order}/logs", actor=self.owner)

    def item_state(self, item):
        return self.ok("GET", f"items/{item}", actor=self.owner)["status"]

    @staticmethod
    def race(calls, probe=None):
        barrier = threading.Barrier(len(calls))
        def run(call):
            barrier.wait(timeout=10)
            return call()
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(calls)) as executor:
            futures = [executor.submit(run, call) for call in calls]
            if probe:
                probe()
            return [future.result(timeout=40) for future in futures]

    def record(self, name, call):
        try:
            call()
        except Exception as error:
            self.checks.append({"check": name, "result": "FAIL", "errorType": type(error).__name__})
            print("FAIL " + name, flush=True)
            raise
        self.checks.append({"check": name, "result": "PASS"})
        print("PASS " + name, flush=True)

    def run(self):
        self.ok("GET", "health")
        self.owner = self.account("物主")
        a, b = self.account("借用者A"), self.account("借用者B")

        def competing():
            item = self.item()
            calls = [lambda actor=actor: self.api("POST", "borrows", self.application(item), actor) for actor in (a, b)]
            result = self.lock_probe(item, calls, self.race) if self.lock_probe else self.race(calls)
            self.check(sorted(r[0] for r in result) == [200, 409], "抢借必须只有一个赢家")
            order = next(r[1]["data"]["id"] for r in result if r[0] == 200)
            self.check(self.item_state(item) == "RESERVED" and len(self.logs(order)) == 1, "抢借状态和日志")
        self.record("两个借用者同时抢借（MySQL模式另验证两个独立连接锁等待）", competing)

        def same_key():
            items, key = [self.item() for _ in range(4)], uuid.uuid4().hex
            calls = [lambda item=item: self.api("POST", "borrows", self.application(item, key), a)
                     for item in items for _ in range(2)]
            result = self.race(calls)
            self.check(all(r[0] == 200 and r[1]["code"] == 0 for r in result), "同号请求均应成功幂等")
            ids = {r[1]["data"]["id"] for r in result}
            self.check(len(ids) == 1 and len(self.logs(next(iter(ids)))) == 1, "同号只产生一个订单与一条日志")
            self.check(sorted(self.item_state(item) for item in items) == ["AVAILABLE"] * 3 + ["RESERVED"], "失败方无占用")
        self.record("同一幂等号跨四件物品、八个并发请求", same_key)

        def accepts():
            order = self.borrow(self.item(), a)
            result = self.race([lambda: self.api("POST", f"borrows/{order}/accept", actor=self.owner)] * 2)
            self.check(sorted(r[0] for r in result) == [200, 409] and len(self.logs(order)) == 2, "重复接受只能转移一次")
        self.record("重复接受只产生一次状态转移", accepts)

        def cancel_accept():
            item = self.item()
            order = self.borrow(item, a)
            result = self.race([lambda: self.api("POST", f"borrows/{order}/accept", actor=self.owner),
                                lambda: self.api("POST", f"borrows/{order}/cancel", actor=a)])
            self.check(result[0][0] in (200, 409) and result[1][0] == 200, "接受取消竞争返回码")
            order_data = self.ok("GET", f"borrows/{order}", actor=self.owner)
            self.check(order_data["status"] == "CANCELLED" and self.item_state(item) == "AVAILABLE", "取消必须释放")
            self.check(len(self.logs(order)) == (3 if result[0][0] == 200 else 2), "取消日志数")
        self.record("接受与取消竞争后释放物品", cancel_accept)

        def offline():
            item = self.item()
            result = self.race([lambda: self.api("POST", "borrows", self.application(item), a),
                                lambda: self.api("POST", f"items/{item}/offline", {}, self.owner)])
            self.check([r[0] for r in result] in ([200, 409], [404, 200]), "申请和下架不能同时成功")
            if result[0][0] == 200:
                self.check(self.item_state(item) == "RESERVED", "申请胜出后应预约")
        self.record("借用申请与物品下架竞争", offline)

        def return_borrow():
            item = self.item()
            order = self.borrow(item, a)
            self.action(order, "accept", self.owner)
            self.action(order, "handover", self.owner)
            self.action(order, "return", a)
            result = self.race([lambda: self.api("POST", f"borrows/{order}/confirm-return", actor=self.owner),
                                lambda: self.api("POST", "borrows", self.application(item), b)])
            self.check(result[0][0] == 200 and result[1][0] in (200, 409), "归还再次借用返回码")
            self.check(len(self.logs(order)) == 5, "归还日志数")
            if result[1][0] == 409:
                self.check(self.item_state(item) == "AVAILABLE", "归还释放物品")
                self.borrow(item, b)
            stale = self.api("POST", f"borrows/{order}/cancel", actor=self.owner)
            self.check(stale[0] == 409 and self.item_state(item) == "RESERVED", "旧订单不能释放新订单")
        self.record("确认归还与再次申请竞争、旧订单隔离", return_borrow)

        if self.sql:
            def rollback():
                item = self.item()
                self.sql("CREATE TRIGGER w3_fail_log BEFORE INSERT ON borrow_logs FOR EACH ROW "
                         "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='week3 isolated rollback'")
                try:
                    response = self.api("POST", "borrows", self.application(item), a)
                    self.check(response[0] == 500, "日志故障应报500")
                    self.check(self.sql(f"SELECT COUNT(*) FROM borrows WHERE item_id={item}") == "0", "订单回滚")
                    self.check(self.sql(f"SELECT CONCAT(status,':',COALESCE(active_borrow_id,0)) FROM items WHERE id={item}") == "AVAILABLE:0", "占用回滚")
                finally:
                    self.sql("DROP TRIGGER IF EXISTS w3_fail_log")
                order = self.borrow(item, a)
                self.sql("CREATE TRIGGER w3_fail_log BEFORE INSERT ON borrow_logs FOR EACH ROW "
                         "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='week3 isolated rollback'")
                try:
                    response = self.api("POST", f"borrows/{order}/accept", actor=self.owner)
                    self.check(response[0] == 500, "状态日志故障应报500")
                    self.check(self.sql(f"SELECT status FROM borrows WHERE id={order}") == "PENDING", "状态回滚")
                    self.check(self.sql(f"SELECT CONCAT(status,':',active_borrow_id) FROM items WHERE id={item}") == f"RESERVED:{order}", "状态回滚后保留原占用")
                    self.check(len(self.logs(order)) == 1, "状态回滚不新增日志")
                finally:
                    self.sql("DROP TRIGGER IF EXISTS w3_fail_log")
            self.record("隔离库日志写入故障：申请和状态转移整体回滚", rollback)

            def invariant():
                invalid = self.sql("SELECT COUNT(*) FROM items i LEFT JOIN borrows b ON b.id=i.active_borrow_id "
                    "WHERE (i.status IN ('AVAILABLE','OFFLINE') AND i.active_borrow_id IS NOT NULL) "
                    "OR (i.status IN ('RESERVED','LENT') AND (b.id IS NULL OR b.item_id<>i.id "
                    "OR (i.status='RESERVED' AND b.status NOT IN ('PENDING','ACCEPTED')) "
                    "OR (i.status='LENT' AND b.status NOT IN ('BORROWING','RETURNING'))))")
                self.check(invalid == "0", "活动订单指针与物品状态不一致")
                self.check(self.sql("SELECT COUNT(*) FROM borrows b LEFT JOIN items i ON i.id=b.item_id "
                    "WHERE b.status IN ('PENDING','ACCEPTED','BORROWING','RETURNING') "
                    "AND (i.active_borrow_id IS NULL OR i.active_borrow_id<>b.id)") == "0", "活动订单缺少物品指针")
            self.record("SQL 核对活动订单指针、物品状态与订单的一致性", invariant)

    def cleanup(self):
        errors = []
        if not self.owner:
            return errors
        try:
            orders = self.ok("GET", "borrows?role=owner&page=1&size=50", actor=self.owner)["list"]
            for order in orders:
                if order["status"] in ("PENDING", "ACCEPTED"):
                    self.action(order["id"], "cancel", self.owner)
                elif order["status"] in ("BORROWING", "RETURNING"):
                    if order["status"] == "BORROWING":
                        self.action(order["id"], "return", self.accounts[order["borrower"]["id"]])
                    self.action(order["id"], "confirm-return", self.owner)
            for item in self.items:
                status, _ = self.api("POST", f"items/{item}/offline", {}, self.owner)
                if status not in (200, 404):
                    errors.append({"itemId": item, "httpStatus": status})
        except Exception as error:
            errors.append({"errorType": type(error).__name__})
        return errors


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--allow-remote", action="store_true")
    parser.add_argument("--output", default="week3-concurrency-results.json")
    args = parser.parse_args()
    url = urllib.parse.urlsplit(args.base_url)
    loopback = url.hostname == "localhost"
    try:
        loopback = loopback or ipaddress.ip_address(url.hostname).is_loopback
    except ValueError:
        pass
    if url.scheme not in ("http", "https") or not url.hostname or url.username or url.password or url.query or url.fragment or not url.path.endswith("/api/"):
        parser.error("base-url must be an HTTP(S) /api/ URL without credentials, query, or fragment")
    if not loopback and not args.allow_remote:
        parser.error("remote test creates dedicated test accounts/items; supply --allow-remote")
    verifier = Verification(args.base_url)
    result = {"checkedAt": dt.datetime.now(dt.timezone.utc).isoformat(), "loopback": loopback,
              "databaseVerified": False, "checks": verifier.checks}
    try:
        verifier.run()
    except Exception as error:
        result["errorType"] = type(error).__name__
    finally:
        result["cleanupErrors"] = verifier.cleanup()
        result["itemIds"] = verifier.items
        result["passed"] = sum(c["result"] == "PASS" for c in verifier.checks)
        result["success"] = "errorType" not in result and not result["cleanupErrors"]
        Path(args.output).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print("Result: " + args.output)
    return 0 if result["success"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
