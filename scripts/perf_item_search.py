#!/usr/bin/env python3
"""附近检索 HTTP 端到端性能测试（第 5 周，1000 条数据）。

只用标准库。默认只读：对已有数据测 GET /api/items 的耗时。
加 --seed N 时先注册一个测试账户，经 POST /api/items 在中心点 6 km 内发布 N 件“【测试】”物品，
测完用 --cleanup 把这些物品下架。**不要对正式云服务器使用 --seed**，只用于本机 H2 或临时库。

    python3 scripts/perf_item_search.py --base http://127.0.0.1:18081/api --seed 1000 --cleanup
"""
import argparse
import json
import math
import random
import statistics
import time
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


def call(method, url, body=None, token=None):
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, method=method)
    request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(request, timeout=10) as response:
        return json.loads(response.read() or b"{}")


def seed(base, count):
    name = "perf" + uuid.uuid4().hex[:10]
    token = call("POST", base + "/auth/register", {"username": name, "password": "perf-pass-123",
                                                   "nickname": "【测试】性能", "contact": "无"})["data"]["token"]
    rng = random.Random(20261214)
    ids = []
    started = time.perf_counter()
    for i in range(count):
        r = 6000 * math.sqrt(rng.random())
        theta = rng.random() * 2 * math.pi
        lat = CENTER[0] + math.degrees(r * math.cos(theta) / EARTH_RADIUS)
        lng = CENTER[1] + math.degrees(r * math.sin(theta) / (EARTH_RADIUS * math.cos(math.radians(CENTER[0]))))
        body = {"title": ("【测试】帐篷 " if i % 5 == 0 else "【测试】物品 ") + str(i),
                "category": CATEGORIES[i % len(CATEGORIES)], "description": "性能测试数据",
                "pickupLat": round(lat, 7), "pickupLng": round(lng, 7), "pickupLabel": "【测试】交接点 %d" % i}
        ids.append(call("POST", base + "/items", body, token)["data"]["id"])
    print("已发布 %d 件，用时 %.1f s（平均 %.1f ms/件）" % (count, time.perf_counter() - started,
                                                 (time.perf_counter() - started) * 1000 / count))
    return token, ids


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


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--base", required=True, help="接口根地址，如 http://127.0.0.1:18081/api")
    parser.add_argument("--seed", type=int, default=0, help="先发布多少件测试物品（只用于本机/临时库）")
    parser.add_argument("--cleanup", action="store_true", help="测完下架本次发布的物品")
    parser.add_argument("--runs", type=int, default=50)
    parser.add_argument("--warmup", type=int, default=10)
    args = parser.parse_args()
    base = args.base.rstrip("/")
    token, ids = seed(base, args.seed) if args.seed else (None, [])
    print("| 场景 | 命中总数 | p50 (ms) | p95 (ms) | 最大 (ms) |\n| --- | --- | --- | --- | --- |")
    for name, query in SCENARIOS:
        total, p50, p95, worst = measure(base, query, args.runs, args.warmup)
        print("| %s | %d | %.2f | %.2f | %.2f |" % (name, total, p50, p95, worst))
    if args.cleanup and ids:
        for item_id in ids:
            call("POST", "%s/items/%d/offline" % (base, item_id), {}, token)
        print("已下架本次发布的 %d 件测试物品" % len(ids))


if __name__ == "__main__":
    main()
