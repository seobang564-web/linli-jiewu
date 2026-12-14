#!/usr/bin/env python3
"""附近检索 HTTP 端到端性能测试（第 5 周，1000 条数据）。

只用标准库。默认只读：对已有数据测 GET /api/items 的耗时，可指向任意服务。
加 --seed N 时先注册一个测试账户，经 POST /api/items 在中心点 6 km 内发布 N 件“【测试】”物品。
**写入只允许本机回环地址**（localhost、127.0.0.0/8、::1），在发出第一个写请求前检查，
因此不会误向云服务器写测试数据。加 --cleanup 时，无论发布或测量中途是否失败（含超时、Ctrl+C），
都会逐件下架本次已创建的物品；发布请求在服务端已成功、客户端却超时没拿到 id 的物品，
通过本次专用测试账户的“我的发布”补查后一并下架。单件失败不影响其余，最后汇总失败项并以非 0 退出。

    python3 scripts/perf_item_search.py --base http://127.0.0.1:18081/api --seed 1000 --cleanup
"""
import argparse
import ipaddress
import json
import math
import random
import statistics
import sys
import time
import urllib.parse
import urllib.request
import uuid

CENTER = (30.5123456, 114.4123456)
EARTH_RADIUS = 6371008.8
CATEGORIES = ["TOOL", "LUGGAGE", "CAMPING", "SPORTS", "ELECTRONICS", "BOOK", "OTHER"]
SCENARIOS = [
    ("半径 500 m，第 1 页 50 条", "radius=500&page=1&size=50"),
    ("半径 1000 m，第 1 页 50 条", "radius=1000&page=1&size=50"),
    ("半径 3000 m，第 1 页 50 条", "radius=3000&page=1&size=50"),
    ("半径 5000 m，第 1 页 50 条", "radius=5000&page=1&size=50"),
    ("半径 10000 m，第 1 页 50 条", "radius=10000&page=1&size=50"),
    ("关键词“帐篷”，3 km", "radius=3000&keyword=%E5%B8%90%E7%AF%B7&page=1&size=20"),
    ("分类 TOOL，3 km", "radius=3000&category=TOOL&page=1&size=20"),
    ("深分页：10 km 第 18 页", "radius=10000&page=18&size=50"),
]


def call(method, url, body=None, token=None, timeout=10):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.loads(response.read() or b"{}")


def is_loopback(base):
    """只认 URL 里真正的主机名：localhost、127.0.0.0/8、::1；“localhost.example.com”等不算。"""
    host = urllib.parse.urlsplit(base).hostname
    if host is None:
        return False
    if host == "localhost":
        return True
    try:
        return ipaddress.ip_address(host).is_loopback
    except ValueError:
        return False


def register(base):
    name = "perf" + uuid.uuid4().hex[:10]
    body = {"username": name, "password": "perf-pass-123", "nickname": "【测试】性能", "contact": "无"}
    return call("POST", base + "/auth/register", body)["data"]["token"]


def seed(base, token, count, created, out=print):
    """逐件发布，每成功一件立即记进 created，中途抛错时调用方仍能拿到已创建的 id 去清理。"""
    rng = random.Random(20261214)
    started = time.perf_counter()
    for i in range(count):
        r = 6000 * math.sqrt(rng.random())
        theta = rng.random() * 2 * math.pi
        lat = CENTER[0] + math.degrees(r * math.cos(theta) / EARTH_RADIUS)
        lng = CENTER[1] + math.degrees(r * math.sin(theta) / (EARTH_RADIUS * math.cos(math.radians(CENTER[0]))))
        body = {"title": ("【测试】帐篷 " if i % 5 == 0 else "【测试】物品 ") + str(i),
                "category": CATEGORIES[i % len(CATEGORIES)], "description": "性能测试数据",
                "pickupLat": round(lat, 7), "pickupLng": round(lng, 7), "pickupLabel": "【测试】交接点 %d" % i}
        created.append(call("POST", base + "/items", body, token)["data"]["id"])
    elapsed = time.perf_counter() - started
    out("已发布 %d 件，用时 %.1f s（平均 %.1f ms/件）" % (count, elapsed, elapsed * 1000 / max(count, 1)))


def measure(base, query, runs, warmup):
    url = "%s/items?lat=%s&lng=%s&%s" % (base, CENTER[0], CENTER[1], query)
    for _ in range(warmup):
        call("GET", url)
    samples, total = [], 0
    for _ in range(runs):
        started = time.perf_counter()
        total = call("GET", url)["data"]["total"]
        samples.append((time.perf_counter() - started) * 1000)
    samples.sort()
    return total, statistics.median(samples), samples[math.ceil(len(samples) * 0.95) - 1], samples[-1]


def list_mine(base, token, page_size=50):
    """本次测试账户仍为可借状态的全部物品 id（账户每次新注册，只含本次发布的测试数据）。"""
    ids, page = [], 1
    while True:
        data = call("GET", "%s/users/me/items?status=AVAILABLE&page=%d&size=%d" % (base, page, page_size),
                    token=token)["data"]
        ids.extend(item["id"] for item in data["list"])
        if not data["list"] or page * page_size >= data["total"]:
            return ids
        page += 1


def cleanup(base, token, ids):
    """逐件下架，单件失败只记录不中断；返回 [(id, 错误描述)]。"""
    failures = []
    for item_id in ids:
        try:
            call("POST", "%s/items/%d/offline" % (base, item_id), {}, token)
        except Exception as error:  # noqa: BLE001 —— 任何失败都要记下并继续清理后面的
            failures.append((item_id, "%s: %s" % (type(error).__name__, error)))
    return failures


def run(argv=None, out=print):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", required=True, help="接口根地址，如 http://127.0.0.1:18081/api")
    parser.add_argument("--seed", type=int, default=0, help="先发布多少件测试物品（只允许本机回环地址）")
    parser.add_argument("--cleanup", action="store_true", help="结束时（含中途失败）下架本次发布的物品")
    parser.add_argument("--runs", type=int, default=50)
    parser.add_argument("--warmup", type=int, default=10)
    args = parser.parse_args(argv)
    base = args.base.rstrip("/")
    if args.seed and not is_loopback(base):
        # 在任何请求之前拒绝，避免向云服务器注册账户或发布测试数据
        raise SystemExit("拒绝写入：--seed 只允许本机回环地址（localhost / 127.0.0.0/8 / ::1），当前为 %s" % base)

    token, created, exit_code = None, [], 0
    try:
        if args.seed:
            token = register(base)
            seed(base, token, args.seed, created, out)
        out("| 场景 | 命中总数 | p50 (ms) | p95 (ms) | 最大 (ms) |\n| --- | --- | --- | --- | --- |")
        for name, query in SCENARIOS:
            total, p50, p95, worst = measure(base, query, args.runs, args.warmup)
            out("| %s | %d | %.2f | %.2f | %.2f |" % (name, total, p50, p95, worst))
    finally:
        if token and args.cleanup:
            failures = cleanup(base, token, created)
            # 发布在服务端已成功、但响应超时没拿到 id 的物品：按本次测试账户补查
            known, orphans = set(created), []
            try:
                orphans = [item_id for item_id in list_mine(base, token) if item_id not in known]
            except Exception as error:  # noqa: BLE001
                failures.append((None, "补查本次测试账户剩余物品失败 %s: %s" % (type(error).__name__, error)))
            failures += cleanup(base, token, orphans)
            total = len(created) + len(orphans)
            out("已下架本次发布的 %d / %d 件测试物品" % (total - sum(1 for i, _ in failures if i is not None), total))
            if orphans:
                out("其中 %d 件为发布响应超时、但服务端已创建的物品（按测试账户补查得到）" % len(orphans))
            if failures:
                exit_code = 1
                out("以下 %d 件下架失败，请手动处理：" % len(failures))
                for item_id, reason in failures:
                    out("  id=%s %s" % ("?" if item_id is None else item_id, reason))
        elif created:
            out("本次发布的 %d 件测试物品未下架（未加 --cleanup），id 范围 %d～%d" % (len(created), min(created), max(created)))
    return exit_code


if __name__ == "__main__":
    sys.exit(run())
