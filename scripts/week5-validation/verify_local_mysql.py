#!/usr/bin/env python3
"""Windows-only rehearsal. Start a new MySQL instance, migrate a week-4 fixture and test the packaged JAR."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import tempfile
import time

from verify_week5 import Verification
from verify_mysql import check_schema, query, run_isolated


ROOT = Path(__file__).resolve().parents[2]
STAGE = ROOT / ".artifacts/linli-week5-deploy"
FIXTURE = """
INSERT INTO users(id,username,password_hash,nickname,contact) VALUES
    (1,'week5owner','unused','owner','test'),(2,'week5borrower','unused','borrower','test');
INSERT INTO items(id,owner_id,title,category,pickup_lat,pickup_lng,pickup_label)
    VALUES(1,1,'fixture','CAMPING',30,114,'test');
INSERT INTO conversations(id,item_id,owner_id,borrower_id) VALUES(1,1,1,2);
INSERT INTO messages(conversation_id,sender_id,content,client_msg_id) VALUES(1,2,'旧版文字','legacy');
"""


def rehearse(port):
    options = ["--no-defaults", "--protocol=tcp", "--host=127.0.0.1", f"--port={port}", "--user=root"]
    source = "linli_jiewu"

    def sql(statement):
        return query(options, statement)

    old = subprocess.check_output(["git", "show", "f442305:docs/数据库设计.sql"], cwd=ROOT).decode("utf-8")
    sql(old + "\n" + FIXTURE)
    try:
        check_schema(sql, source)
    except RuntimeError as error:
        if "chat_files" not in str(error):
            raise
    else:
        raise AssertionError("pre-003 schema passed the attachment preflight")
    print("PASS 旧版七表结构在启动前被拒绝", flush=True)
    for _ in range(2):
        for name in ("002_images.sql", "003_chat_attachments.sql", "004_profile_recovery_orders.sql"):
            sql((STAGE / name).read_text(encoding="utf-8-sig"))
        check_schema(sql, source)
        if sql("SELECT COUNT(*) FROM linli_jiewu.messages WHERE type='TEXT' AND content='旧版文字' "
               "AND attachment_id IS NULL AND payload IS NULL") != "1":
            raise AssertionError("old message changed during migration")
    print("PASS 002/003/004 连续执行两次，旧消息保留并默认为 TEXT", flush=True)
    result = ROOT / ".artifacts/week5-local-mysql-results.json"
    args = argparse.Namespace(jar=STAGE / "app.jar", source_database=source, output=result)
    expected = ROOT / ".artifacts/linli-week5-validation/expected-jar-sha256.txt"
    if hashlib.sha256(args.jar.read_bytes()).hexdigest() != expected.read_text().strip():
        raise RuntimeError("deployment and validation JAR hashes differ")
    code = run_isolated(args, Verification, 5, {"BORROW_EXPIRY_CRON": "*/1 * * * * *"}, local_port=port)
    report = json.loads(result.read_text(encoding="utf-8"))
    report["migration"] = {"from": "f442305", "rejectedBefore003": True, "runs": 2, "legacyTextPreserved": True}
    result.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    return code


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysql-home", type=Path, required=True)
    args = parser.parse_args()
    if os.name != "nt":
        parser.error("requires a Windows MySQL 8 distribution")
    home = args.mysql_home.resolve(strict=True)
    for folder in (".logs", ".tools"):
        (ROOT / folder).mkdir(exist_ok=True)
    for tool in ("mysql", "mysqld", "mysqldump", "mysqladmin"):
        if not (home / "bin" / (tool + ".exe")).is_file():
            parser.error(f"missing {tool}.exe")
    os.environ["PATH"] = str(home / "bin") + os.pathsep + os.environ["PATH"]
    os.environ.pop("SSLKEYLOGFILE", None)
    with tempfile.TemporaryDirectory(prefix="week5-mysql-", dir=ROOT / ".tools") as directory:
        work = Path(directory)
        command = [str(home / "bin/mysqld.exe"), "--no-defaults", f"--basedir={home}",
                   f"--datadir={work / 'data'}", "--console", "--secure-file-priv=NULL"]
        with (ROOT / ".logs/week5-mysqld.log").open("wb") as log:
            subprocess.run(command + ["--initialize-insecure"], check=True, timeout=120,
                           stdout=log, stderr=subprocess.STDOUT, cwd=work)
            with socket.socket() as listener:
                listener.bind(("127.0.0.1", 0))
                port = listener.getsockname()[1]
            init = work / "init.sql"
            password = secrets.token_hex(32)
            init.write_text(f"ALTER USER 'root'@'localhost' IDENTIFIED BY '{password}';\n", encoding="ascii")
            process = subprocess.Popen(command + ["--mysqlx=OFF", "--bind-address=127.0.0.1", f"--port={port}",
                                       f"--init-file={init}", "--default-time-zone=+08:00"],
                                       stdout=log, stderr=subprocess.STDOUT, cwd=work)
            os.environ["MYSQL_PWD"] = password
            options = ["--no-defaults", "--protocol=tcp", "--host=127.0.0.1", f"--port={port}", "--user=root"]
            ready = False
            try:
                for _ in range(45):
                    if process.poll() is not None:
                        raise RuntimeError("mysqld exited; inspect .logs/week5-mysqld.log")
                    try:
                        if query(options, "SELECT @@port") == str(port):
                            ready = True
                            break
                    except RuntimeError:
                        time.sleep(1)
                if not ready:
                    raise RuntimeError("temporary MySQL did not start")
                init.unlink()
                return rehearse(port)
            finally:
                try:
                    if ready and process.poll() is None:
                        subprocess.run(["mysqladmin", *options, "shutdown"], timeout=30, check=True)
                        process.wait(timeout=15)
                finally:
                    if process.poll() is None:
                        process.terminate()
                        process.wait(timeout=15)


if __name__ == "__main__":
    raise SystemExit(main())
