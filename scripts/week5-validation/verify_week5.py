#!/usr/bin/env python3
"""Week 5: real HTTP multipart, chat attachments, unread counts and WebSocket regression."""
import base64
import json
from pathlib import Path
import sys
import urllib.error
import urllib.request
import uuid

legacy = Path(__file__).resolve().parents[1] / "week4-validation"
if not Path(__file__).with_name("verify_week4.py").is_file() and legacy.is_dir():
    sys.path.insert(0, str(legacy))
from verify_week4 import Verification as PreviousVerification, main


class Verification(PreviousVerification):
    def binary(self, path, actor, data=None, content_type=None):
        headers = {"Connection": "close"}
        if actor:
            headers["Authorization"] = "Bearer " + actor["token"]
        if content_type:
            headers["Content-Type"] = content_type
        request = urllib.request.Request(self.base + path, data, headers)
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            response = opener.open(request, timeout=30)
        except urllib.error.HTTPError as error:
            response = error
        with response:
            return response.code, response.headers, response.read()

    def upload(self, path, actor, name, mime, payload):
        boundary = uuid.uuid4().hex
        data = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\n'
                f'Content-Type: {mime}\r\n\r\n').encode() + payload + f'\r\n--{boundary}--\r\n'.encode()
        status, _, body = self.binary(path, actor, data, "multipart/form-data; boundary=" + boundary)
        self.check(status == 200, f"POST {path}: HTTP {status}")
        return json.loads(body)["data"]

    def unread(self, actor):
        return self.ok("GET", "conversations/unread", actor=actor)["unread"]

    def run(self):
        super().run()
        borrower = self.account("附件借用者")
        stranger = self.account("附件旁观者")
        owner = self.owner

        def summary():
            item = self.item()
            first = self.open(item, borrower)
            other = self.open(item, stranger)
            order = self.borrow(item, borrower)
            self.check(self.conversation(first, owner)["latestBorrow"] == {"id": order, "status": "PENDING"},
                       "会话关联当前借用者的订单")
            self.check(self.conversation(other, stranger)["latestBorrow"] is None, "同一物品其他用户的订单不可见")
            self.check(self.api("GET", "conversations/unread")[0] == 401, "未登录不能读取未读汇总")
            before = self.unread(owner)
            self.send_message(first, borrower)
            self.send_message(other, stranger)
            self.check(self.unread(owner) == before + 2 and self.unread(borrower) == 0, "跨会话未读只计接收方")
            self.ok("POST", f"conversations/{first}/read", actor=owner)
            self.check(self.unread(owner) == before + 1, "已读只清除当前会话")
            self.action(order, "cancel", borrower)
            self.check(self.conversation(first, borrower)["latestBorrow"]["status"] == "CANCELLED", "最近订单状态同步")
        self.record("最近订单按借用者隔离、跨会话未读汇总与单会话清零", summary)

        def files():
            conversation = self.open(self.item(), borrower)
            path = f"conversations/{conversation}/messages"
            payload = "【测试】第五周交接清单".encode()
            file = self.upload("chat-files", borrower, "week5.txt", "text/plain", payload)
            download = "chat-files/" + file["fileId"]
            self.check(self.binary(download, borrower)[2] == payload, "上传者可取回原文件")
            self.check(self.binary(download, owner)[0] == 404, "未发送文件不能被会话对方读取")
            body = {"clientMsgId": uuid.uuid4().hex, "type": "FILE", "fileId": file["fileId"]}
            self.check(self.api("POST", path, body, owner)[0] == 403, "不能发送他人上传的文件")
            before = self.unread(owner)
            with self.socket(owner) as recipient, self.socket(stranger) as outsider:
                rows = self.race([lambda: self.ok("POST", path, body, borrower)] * 8)
                self.check(len({row["id"] for row in rows}) == 1 and self.unread(owner) == before + 1,
                           "附件八路重发只产生一条消息和一次未读")
                event = recipient.event("MESSAGE", message=rows[0]["id"])
                self.check(event["type"] == "FILE" and event["attachment"]["fileId"] == file["fileId"],
                           "推送文件与保存的附件一致")
                recipient.quiet()
                outsider.quiet()
            for actor in (owner, borrower):
                status, headers, content = self.binary(download, actor)
                self.check(status == 200 and content == payload and headers.get_content_type() == "application/octet-stream"
                           and headers.get("X-Content-Type-Options") == "nosniff"
                           and headers.get_content_disposition() == "attachment", "文件字节和下载响应头")
            self.check(self.binary(download, stranger)[0] == 404 and self.binary(download, None)[0] == 401,
                       "旁观者和未登录用户不能下载")
            history = self.ok("GET", path, actor=owner)
            self.check(len(history) == 1 and history[0]["attachment"]["fileId"] == file["fileId"], "历史附件只保存一次")
        self.record("文件上传、八路幂等、推送、会话双方下载及旁观者隔离", files)

        def media():
            conversation = self.open(self.item(), borrower)
            path = f"conversations/{conversation}/messages"
            png = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
            image = self.upload("images", borrower, "week5.png", "image/png", png)
            picture = {"clientMsgId": uuid.uuid4().hex, "type": "IMAGE", "imageId": image["imageId"]}
            self.check(self.api("POST", path, picture, owner)[0] == 403, "拒绝引用其他人上传的图片")
            point = {"clientMsgId": uuid.uuid4().hex, "type": "LOCATION",
                     "location": {"lat": 91, "lng": 114.4123456, "label": "  【测试】东门  "}}
            self.check(self.api("POST", path, point, owner)[0] == 400, "拒绝超范围位置")
            point["location"]["lat"] = 30.51234567
            with self.socket(owner) as recipient:
                saved = self.ok("POST", path, picture, borrower)
                event = recipient.event("MESSAGE", message=saved["id"])
                self.check(event["attachment"]["url"] == image["url"], "图片推送地址")
            self.ok("POST", path, point, owner)
            self.send_message(conversation, borrower, content="【测试】兼容旧客户端")
            history = self.ok("GET", path, actor=borrower)
            self.check([row["type"] for row in history] == ["IMAGE", "LOCATION", "TEXT"], "附件与旧版文字历史顺序")
            self.check(history[0]["attachment"]["url"] == image["url"] and
                       history[1]["attachment"] == {"lat": 30.5123457, "lng": 114.4123456, "label": "【测试】东门"},
                       "图片与位置保存、坐标精度和名称去空白")
        self.record("图片归属与推送、位置校验与历史回读、旧版文字兼容", media)

        if self.sql:
            def permission_rollback():
                conversation = self.open(self.item(), borrower)
                path = f"conversations/{conversation}/messages"
                file = self.upload("chat-files", borrower, "rollback.txt", "text/plain", b"week5")
                download = "chat-files/" + file["fileId"]
                body = {"clientMsgId": uuid.uuid4().hex, "type": "FILE", "fileId": file["fileId"]}
                before = self.unread(owner)
                with self.socket(owner) as recipient:
                    self.sql("CREATE TRIGGER w5_fail_preview BEFORE UPDATE ON conversations FOR EACH ROW "
                             "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='week5 isolated rollback'")
                    try:
                        status, envelope = self.api("POST", path, body, borrower)
                        self.check(status == 500 and envelope["code"] == 50000, "附件写入故障应报 500")
                        self.check(self.binary(download, owner)[0] == 404 and self.unread(owner) == before,
                                   "附件回滚不能授予下载权限或增加未读")
                        self.check(self.ok("GET", path, actor=owner) == [], "附件回滚后历史为空")
                        recipient.quiet()
                    finally:
                        self.sql("DROP TRIGGER IF EXISTS w5_fail_preview")
                    saved = self.ok("POST", path, body, borrower)
                    recipient.event("MESSAGE", message=saved["id"])
                    self.check(self.binary(download, owner)[2] == b"week5" and self.unread(owner) == before + 1,
                               "原编号重试成功后下载权限和未读生效")
            self.record("隔离MySQL附件回滚不授予下载权限、不推送，原编号可重试", permission_rollback)


if __name__ == "__main__":
    raise SystemExit(main(Verification, week=5))
