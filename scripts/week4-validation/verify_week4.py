#!/usr/bin/env python3
"""Week 4 HTTP/WebSocket checks; SQL and expiry fixtures run only in a disposable database."""
import argparse
from contextlib import ExitStack
import datetime as dt
import ipaddress
import json
from pathlib import Path
import sys
import time
import urllib.parse

legacy = Path(__file__).resolve().parents[1] / "week3-validation"
if not Path(__file__).with_name("verify_week3.py").is_file() and legacy.is_dir():
    sys.path.insert(0, str(legacy))
from verify_week3 import Verification as PreviousVerification
from ws_client import Client, Rejected


class Verification(PreviousVerification):
    def account(self, label):
        account = super().account(label)
        # Fixtures retain the established test naming convention; no credentials are written to results.
        return account

    def open(self, item, actor):
        return self.ok("POST", "conversations", {"itemId": item}, actor)["id"]

    def send_message(self, conversation, actor, key=None, content="【测试】第四周聊天验收"):
        import uuid
        return self.ok("POST", f"conversations/{conversation}/messages",
                       {"content": content, "clientMsgId": key or uuid.uuid4().hex}, actor)

    def conversation(self, conversation, actor):
        rows = self.ok("GET", "conversations?page=1&size=50", actor=actor)["list"]
        return next(row for row in rows if row["id"] == conversation)

    def socket(self, actor):
        return Client(self.base, actor["token"])

    def run(self):
        import uuid
        super().run()
        borrower = next(actor for key, actor in self.accounts.items() if key != self.owner["user"]["id"])
        stranger = self.account("第四周旁观者")

        def associations():
            item = self.item()
            order = self.borrow(item, borrower)
            detail = self.ok("GET", f"borrows/{order}", actor=borrower)
            conversation = self.open(item, borrower)
            self.check(detail["conversationId"] == conversation and conversation > 0, "申请自动关联唯一会话")
            result = self.race([lambda: self.open(item, borrower)] * 6)
            self.check(set(result) == {conversation}, "并发打开会话不能重复")
            for method, suffix, body in (("GET", "messages", None), ("POST", "read", None),
                                         ("POST", "messages", {"content": "越权", "clientMsgId": uuid.uuid4().hex})):
                status, envelope = self.api(method, f"conversations/{conversation}/{suffix}", body, stranger)
                self.check(status == 403 and envelope["code"] == 40301, "旁观者不得读取或写入会话")
            self.check("contact" not in self.conversation(conversation, borrower)["peer"], "会话不公开联系方式")
        self.record("聊天会话唯一性、订单关联与越权隔离", associations)

        def messages():
            conversation = self.open(self.item(), borrower)
            key = uuid.uuid4().hex.upper()
            first = self.send_message(conversation, borrower, key)
            repeated = self.send_message(conversation, borrower, key.lower(), "【测试】失败重试改变内容")
            self.check(first["id"] == repeated["id"], "重复发送必须返回原消息")
            self.check(self.conversation(conversation, self.owner)["unread"] == 1, "幂等发送只增加一次未读")
            self.check(self.conversation(conversation, borrower)["unread"] == 0, "发送者未读不变")
            second = self.send_message(conversation, self.owner)
            third = self.send_message(conversation, borrower)
            history = self.ok("GET", f"conversations/{conversation}/messages?limit=2", actor=borrower)
            after = self.ok("GET", f"conversations/{conversation}/messages?afterId={first['id']}&limit=1", actor=self.owner)
            before = self.ok("GET", f"conversations/{conversation}/messages?beforeId={third['id']}&limit=2", actor=self.owner)
            self.check([row["id"] for row in history] == [second["id"], third["id"]], "历史页按id升序")
            self.check([row["id"] for row in after] == [second["id"]], "afterId连续补拉")
            self.check([row["id"] for row in before] == [first["id"], second["id"]], "beforeId历史分页")
            self.ok("POST", f"conversations/{conversation}/read", actor=self.owner)
            self.check(self.conversation(conversation, self.owner)["unread"] == 0 and
                       self.conversation(conversation, borrower)["unread"] == 1, "只清零本人未读")
        self.record("消息持久化、幂等、未读与双向游标", messages)

        def concurrent_messages():
            conversation = self.open(self.item(), borrower)
            key = uuid.uuid4().hex
            result = self.race([lambda: self.send_message(conversation, borrower, key)] * 8)
            self.check(len({row["id"] for row in result}) == 1, "八路重发只产生一条消息")
            self.check(self.conversation(conversation, self.owner)["unread"] == 1, "八路重发只增加一次未读")
            other = self.open(self.item(), borrower)
            cross_key = uuid.uuid4().hex
            result = self.race([lambda conv=conv: self.api("POST", f"conversations/{conv}/messages",
                {"content": "【测试】跨会话编号竞争", "clientMsgId": cross_key}, borrower) for conv in (conversation, other)])
            self.check(sorted(row[0] for row in result) == [200, 409], "跨会话编号竞争只有一个赢家")
            self.check(sum(self.conversation(conv, self.owner)["unread"] for conv in (conversation, other)) == 2,
                       "跨会话失败方未增加未读")
        self.record("消息八路并发重试与跨会话唯一键竞争", concurrent_messages)

        def authentication():
            for token in (None, "", "invalid-token"):
                try:
                    with Client(self.base, token):
                        pass
                except Rejected as error:
                    self.check(error.status == 401, "无效握手必须返回401")
                else:
                    raise AssertionError("无效握手意外通过")
            try:
                with Client(self.base, self.owner["token"], origin="https://unrelated.invalid"):
                    pass
            except Rejected as error:
                self.check(error.status == 403, "跨源浏览器应返回403")
            else:
                raise AssertionError("跨源浏览器意外通过")
        self.record("WebSocket真实握手鉴权与浏览器来源限制", authentication)

        def message_push():
            conversation = self.open(self.item(), borrower)
            with ExitStack() as stack:
                owner_a, owner_b, sender, outsider = [stack.enter_context(self.socket(actor))
                    for actor in (self.owner, self.owner, borrower, stranger)]
                key = uuid.uuid4().hex
                saved = self.send_message(conversation, borrower, key)
                for recipient in (owner_a, owner_b):
                    event = recipient.event("MESSAGE", message=saved["id"])
                    self.check(event["conversationId"] == conversation and event["content"] == saved["content"], "推送对应已保存消息")
                self.send_message(conversation, borrower, key)
                for client in (owner_a, owner_b, sender, outsider):
                    client.quiet()
                calls = [lambda: self.send_message(conversation, borrower) for _ in range(8)]
                expected = {row["id"] for row in self.race(calls)}
                for recipient in (owner_a, owner_b):
                    actual = [recipient.event("MESSAGE")["id"] for _ in range(8)]
                    self.check(len(set(actual)) == 8 and set(actual) == expected, "八路并发投递无重复或遗漏")
                sender.quiet(); outsider.quiet()
        self.record("真实WebSocket多连接投递、幂等与账户隔离", message_push)

        def borrow_push():
            item = self.item()
            with self.socket(self.owner) as owner_ws, self.socket(borrower) as borrower_ws:
                order = self.borrow(item, borrower)
                for client in (owner_ws, borrower_ws):
                    client.event("BORROW_UPDATED", order=order, state="PENDING")
                for action, state, actor in (("accept", "ACCEPTED", self.owner), ("handover", "BORROWING", self.owner),
                        ("return", "RETURNING", borrower), ("deny-return", "BORROWING", self.owner),
                        ("return", "RETURNING", borrower), ("confirm-return", "COMPLETED", self.owner)):
                    self.action(order, action, actor)
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=order, state=state)
                for action, actor in (("reject", self.owner), ("cancel", borrower)):
                    order = self.borrow(item, borrower)
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=order, state="PENDING")
                    self.action(order, action, actor)
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=order, state="CANCELLED")
        self.record("新申请与七种借还状态操作的双方实时推送", borrow_push)

        def recovery():
            conversation = self.open(self.item(), borrower)
            with self.socket(self.owner) as client:
                first = self.send_message(conversation, borrower)
                client.event("MESSAGE", message=first["id"])
            missed = self.send_message(conversation, borrower)
            with self.socket(self.owner) as client:
                client.quiet()
                recovered = self.ok("GET", f"conversations/{conversation}/messages?afterId={first['id']}", actor=self.owner)
                self.check([row["id"] for row in recovered] == [missed["id"]], "离线消息由游标补拉")
                saved = self.send_message(conversation, borrower)
                client.event("MESSAGE", message=saved["id"])
        self.record("断线后持久消息补拉与重连后继续推送", recovery)

        if self.sql:
            def rollback():
                conversation = self.open(self.item(), borrower)
                with self.socket(self.owner) as owner_ws:
                    self.sql("CREATE TRIGGER w4_fail_preview BEFORE UPDATE ON conversations FOR EACH ROW "
                             "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='week4 isolated rollback'")
                    key = uuid.uuid4().hex
                    try:
                        status, envelope = self.api("POST", f"conversations/{conversation}/messages",
                            {"content": "【测试】消息回滚", "clientMsgId": key}, borrower)
                        self.check(status == 500 and envelope["code"] == 50000, "消息故障必须报500")
                        self.check(self.sql(f"SELECT COUNT(*) FROM messages WHERE conversation_id={conversation}") == "0", "消息插入回滚")
                        self.check(self.sql(f"SELECT CONCAT(owner_unread,':',borrower_unread,':',COALESCE(last_message,'NULL')) FROM conversations WHERE id={conversation}") == "0:0:NULL", "预览与未读回滚")
                        owner_ws.quiet()
                    finally:
                        self.sql("DROP TRIGGER IF EXISTS w4_fail_preview")
                    saved = self.send_message(conversation, borrower, key)
                    owner_ws.event("MESSAGE", message=saved["id"])
            self.record("隔离MySQL聊天故障整体回滚且不误推送", rollback)

            def expiry():
                item = self.item()
                with self.socket(self.owner) as owner_ws, self.socket(borrower) as borrower_ws:
                    order = self.borrow(item, borrower)
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=order, state="PENDING")
                    self.sql(f"UPDATE borrows SET created_at='1999-12-31 12:00:00',expires_at='2000-01-01 00:00:00' WHERE id={order}")
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=order, state="CANCELLED", timeout=12)
                    detail = self.ok("GET", f"borrows/{order}", actor=self.owner)
                    self.check(detail["cancelType"] == "EXPIRED" and self.item_state(item) == "AVAILABLE", "真实调度取消并释放")
                    self.check(self.sql(f"SELECT active_borrow_id IS NULL FROM items WHERE id={item}") == "1", "到期活动指针清空")
                    logs = self.logs(order)
                    self.check(len(logs) == 2 and logs[-1]["actor"] is None, "到期只写一条系统日志")
                    next_order = self.borrow(item, borrower)
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=next_order, state="PENDING")
                    self.action(next_order, "accept", self.owner)
                    for client in (owner_ws, borrower_ws):
                        client.event("BORROW_UPDATED", order=next_order, state="ACCEPTED")
                    self.sql(f"UPDATE borrows SET expires_at='2000-01-01 00:00:00',due_at='2000-01-02 00:00:00' WHERE id={next_order}")
                    time.sleep(2.2)
                    self.check(len(self.logs(order)) == 2, "后续调度不重复取消")
                    accepted = self.ok("GET", f"borrows/{next_order}", actor=self.owner)
                    self.check(accepted["status"] == "ACCEPTED" and self.item_state(item) == "RESERVED", "已接受订单不被到期扫描释放")
                    owner_ws.quiet(); borrower_ws.quiet()
            self.record("隔离MySQL真实定时扫描、系统日志、释放与超时推送", expiry)


def main(verifier_type=Verification, week=4):
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", required=True)
    parser.add_argument("--allow-remote", action="store_true")
    parser.add_argument("--output", default=f"week{week}-http-ws-results.json")
    args = parser.parse_args()
    url = urllib.parse.urlsplit(args.base_url)
    loopback = url.hostname == "localhost"
    try:
        loopback = loopback or ipaddress.ip_address(url.hostname).is_loopback
    except ValueError:
        pass
    if url.scheme not in ("http", "https") or not url.hostname or url.username or url.password or url.query or url.fragment or not url.path.endswith("/api/"):
        parser.error("base-url must be an HTTP(S) /api/ URL without credentials, query or fragment")
    if not loopback and not args.allow_remote:
        parser.error("remote tests create dedicated test accounts/items; supply --allow-remote")
    verifier = verifier_type(args.base_url)
    result = {"checkedAt": dt.datetime.now(dt.timezone.utc).isoformat(), "loopback": loopback,
              "databaseVerified": False, "checks": verifier.checks}
    try:
        verifier.run()
    except Exception as error:
        result["errorType"] = type(error).__name__
        if isinstance(error, AssertionError):
            result["error"] = str(error)
            print(result["error"], flush=True)
    finally:
        result["cleanupErrors"] = verifier.cleanup()
        result["itemIds"] = verifier.items
        result["passed"] = sum(row["result"] == "PASS" for row in verifier.checks)
        result["success"] = "errorType" not in result and not result["cleanupErrors"]
        Path(args.output).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
        print("Result: " + args.output, flush=True)
    return 0 if result["success"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
