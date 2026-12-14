"""perf_item_search.py 的写入范围与异常清理（不发真实请求）。

    python3 -m unittest discover -s scripts/tests -v
"""
import os
import socket
import sys
import unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import perf_item_search as perf  # noqa: E402

LOCAL = "http://127.0.0.1:18081/api"


class FakeServer:
    """记录每个请求，并模拟服务端物品状态；可指定第几次发布超时（及超时前是否已创建）、
    哪些 id 下架失败、测量时超时、补查“我的发布”失败。"""

    def __init__(self, fail_publish_at=None, created_before_timeout=False, fail_offline=(),
                 fail_measure=False, fail_mine=False):
        self.requests = []
        self.next_id = 100
        self.publishes = 0
        self.status = {}
        self.fail_publish_at = fail_publish_at
        self.created_before_timeout = created_before_timeout
        self.fail_offline = set(fail_offline)
        self.fail_measure = fail_measure
        self.fail_mine = fail_mine

    def __call__(self, method, url, body=None, token=None, timeout=10):
        self.requests.append((method, url))
        if url.endswith("/auth/register"):
            return {"data": {"token": "t"}}
        if method == "POST" and url.endswith("/items"):
            self.publishes += 1
            timeout = self.publishes == self.fail_publish_at
            if timeout and not self.created_before_timeout:
                raise socket.timeout("timed out")
            self.next_id += 1
            self.status[self.next_id] = "AVAILABLE"
            if timeout:  # 服务端已写入，客户端读响应超时
                raise socket.timeout("timed out")
            return {"data": {"id": self.next_id}}
        if url.endswith("/offline"):
            item_id = int(url.rsplit("/", 2)[-2])
            if item_id in self.fail_offline:
                raise OSError("connection reset")
            self.status[item_id] = "OFFLINE"
            return {"data": {}}
        if "/users/me/items" in url:
            if self.fail_mine:
                raise OSError("connection reset")
            query = dict(part.split("=") for part in url.split("?", 1)[1].split("&"))
            page, size = int(query["page"]), int(query["size"])
            ids = sorted((i for i, s in self.status.items() if s == query["status"]), reverse=True)
            return {"data": {"total": len(ids), "list": [{"id": i} for i in ids[(page - 1) * size:page * size]]}}
        if method == "GET":
            if self.fail_measure:
                raise socket.timeout("timed out")
            return {"data": {"total": 0}}
        raise AssertionError("unexpected request %s %s" % (method, url))

    def offlined(self):
        return [int(url.rsplit("/", 2)[-2]) for method, url in self.requests if url.endswith("/offline")]


class PerfScriptTest(unittest.TestCase):
    def run_script(self, server, *argv):
        lines = []
        with mock.patch.object(perf, "call", server):
            code = perf.run(["--base", LOCAL, "--runs", "1", "--warmup", "0", *argv], out=lines.append)
        return code, lines

    def test_loopback_detection(self):
        for base in ["http://127.0.0.1:18081/api", "http://localhost:8080/api", "http://[::1]:8080/api",
                     "http://127.10.0.1/api"]:
            self.assertTrue(perf.is_loopback(base), base)
        for base in ["http://111.230.1.1:8080/api", "http://10.0.2.2:8080/api", "http://example.com/api",
                     "http://localhost.example.com/api", "http://127.0.0.1.example.com/api", "not a url"]:
            self.assertFalse(perf.is_loopback(base), base)

    def test_seed_to_non_loopback_is_rejected_before_any_request(self):
        server = FakeServer()
        with mock.patch.object(perf, "call", server):
            with self.assertRaises(SystemExit) as raised:
                perf.run(["--base", "http://111.230.1.1:8080/api", "--seed", "3", "--cleanup"], out=lambda _: None)
        self.assertIn("拒绝写入", str(raised.exception))
        self.assertEqual([], server.requests)

    def test_read_only_mode_may_target_any_host(self):
        server = FakeServer()
        with mock.patch.object(perf, "call", server):
            code = perf.run(["--base", "http://111.230.1.1:8080/api", "--runs", "1", "--warmup", "0"], out=lambda _: None)
        self.assertEqual(0, code)
        self.assertTrue(all(method == "GET" for method, _ in server.requests))

    def test_timeout_while_publishing_still_cleans_created_items(self):
        server = FakeServer(fail_publish_at=3)
        with self.assertRaises(socket.timeout):
            self.run_script(server, "--seed", "5", "--cleanup")
        self.assertEqual([101, 102], server.offlined())

    def test_item_created_on_server_but_response_timed_out_is_found_and_cleaned(self):
        server = FakeServer(fail_publish_at=3, created_before_timeout=True)
        lines = []
        with mock.patch.object(perf, "call", server):
            with self.assertRaises(socket.timeout):
                perf.run(["--base", LOCAL, "--seed", "5", "--cleanup"], out=lines.append)
        # 103 没有返回给客户端，但服务端已创建，也要被下架
        self.assertEqual([101, 102, 103], server.offlined())
        self.assertEqual({"OFFLINE"}, set(server.status.values()))
        self.assertIn("已下架本次发布的 3 / 3 件测试物品", lines)
        self.assertTrue(any("1 件为发布响应超时" in line for line in lines))

    def test_failure_to_query_leftovers_is_reported(self):
        server = FakeServer(fail_mine=True)
        code, lines = self.run_script(server, "--seed", "2", "--cleanup")
        self.assertEqual(1, code)
        self.assertEqual([101, 102], server.offlined())
        self.assertTrue(any("id=?" in line and "补查" in line for line in lines))

    def test_list_mine_walks_all_pages(self):
        server = FakeServer()
        server.status = {i: "AVAILABLE" for i in range(1, 121)}
        server.status[7] = "OFFLINE"
        with mock.patch.object(perf, "call", server):
            ids = perf.list_mine(LOCAL, "t")
        self.assertEqual(sorted(set(range(1, 121)) - {7}), sorted(ids))
        self.assertEqual(3, sum("/users/me/items" in url for _, url in server.requests))

    def test_timeout_while_measuring_still_cleans_all_items(self):
        server = FakeServer(fail_measure=True)
        with self.assertRaises(socket.timeout):
            self.run_script(server, "--seed", "4", "--cleanup")
        self.assertEqual([101, 102, 103, 104], server.offlined())

    def test_single_cleanup_failure_does_not_skip_others_and_is_reported(self):
        server = FakeServer(fail_offline={101})
        code, lines = self.run_script(server, "--seed", "3", "--cleanup")
        self.assertEqual(1, code)
        self.assertEqual([101, 102, 103], server.offlined())
        self.assertIn("已下架本次发布的 2 / 3 件测试物品", lines)
        self.assertTrue(any("id=101" in line and "OSError" in line for line in lines))

    def test_without_cleanup_created_ids_are_reported(self):
        server = FakeServer()
        code, lines = self.run_script(server, "--seed", "2")
        self.assertEqual(0, code)
        self.assertEqual([], server.offlined())
        self.assertTrue(any("未下架" in line and "101～102" in line for line in lines))


if __name__ == "__main__":
    unittest.main()
