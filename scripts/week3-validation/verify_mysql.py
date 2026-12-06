#!/usr/bin/env python3
"""Run deployed JAR against a disposable copy of MySQL schema, never production data."""
import argparse
import base64
import datetime as dt
import hashlib
import json
import os
import pwd
import re
import shutil
import socket
import subprocess
import tempfile
import time
import uuid
from pathlib import Path
from verify_week3 import Verification


def mysql(sql, database=None):
    command = ["mysql", "--protocol=socket", "--batch", "--skip-column-names", "--default-character-set=utf8mb4"]
    if database:
        command.append(database)
    result = subprocess.run(command, input=sql + ";\n", text=True, encoding="utf-8", capture_output=True, timeout=20)
    if result.returncode:
        raise RuntimeError("MySQL command failed; inspect server prerequisites (credentials are not printed)")
    return result.stdout.strip()


def main(verifier_type=Verification, week=3, expected_hash_file=None, environment_overrides=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--jar", default="/opt/linli/app.jar")
    parser.add_argument("--source-database", default="linli_jiewu")
    parser.add_argument("--output", default=f"week{week}-mysql-results.json")
    args = parser.parse_args()
    if os.geteuid() != 0:
        parser.error("run using sudo python3 verify_mysql.py")
    if not re.fullmatch(r"[A-Za-z0-9_]+", args.source_database):
        parser.error("invalid source database")
    for command in ("mysql", "mysqldump", "java", "runuser"):
        if not shutil.which(command):
            parser.error("missing command: " + command)
    jar = Path(args.jar).resolve(strict=True)
    service_user = pwd.getpwnam("linli")
    # Values used by DROP/CREATE are always generated here, never supplied by the caller.
    isolated = f"linli_w{week}v_" + uuid.uuid4().hex[:12]
    expected_hash_file = Path(expected_hash_file) if expected_hash_file else Path(__file__).with_name("expected-jar-sha256.txt")
    actual_hash = hashlib.sha256(jar.read_bytes()).hexdigest()
    if expected_hash_file.exists() and expected_hash_file.read_text().strip() != actual_hash:
        parser.error(f"deployed JAR differs from the week-{week} artifact; stop and check deployment")
    work = Path(tempfile.mkdtemp(prefix=f"linli-week{week}-verify-"))
    work.chmod(0o750)
    os.chown(work, service_user.pw_uid, service_user.pw_gid)
    result = {"checkedAt": dt.datetime.now(dt.timezone.utc).isoformat(), "sourceDataModified": False,
              "isolatedDatabase": isolated, "jarSha256": actual_hash,
              "checks": [], "logPath": str(work / "server.log"), "cleanupErrors": []}
    process = None
    database_created = user_created = False
    log = None
    exit_code = 1
    try:
        version = mysql("SELECT VERSION()")
        if not re.match(r"^(8|9)\.", version) or "MariaDB" in version:
            raise RuntimeError("MySQL 8 or 9 is required")
        result["mysqlVersion"] = version
        result["globalIsolation"] = mysql("SELECT @@GLOBAL.transaction_isolation")
        tables = ["users", "images", "items", "borrows", "borrow_logs", "conversations", "messages"]
        table_names = ",".join("'" + table + "'" for table in tables)
        engine_count = mysql(f"SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='{args.source_database}' AND TABLE_NAME IN ({table_names}) AND ENGINE='InnoDB'")
        key = mysql(f"SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA='{args.source_database}' AND TABLE_NAME='borrows' AND INDEX_NAME='uk_borrows_request' AND NON_UNIQUE=0")
        if engine_count != "7" or key != "borrower_id,request_id":
            raise RuntimeError("source tables must use InnoDB and borrower_id/request_id unique key")
        result["schema"] = {"innodbTables": 7, "idempotencyUniqueKey": key}
        dump = subprocess.run(["mysqldump", "--protocol=socket", "--no-data", "--no-tablespaces", "--skip-lock-tables",
                               "--skip-add-drop-table", "--skip-comments", "--skip-triggers",
                               "--set-gtid-purged=OFF", args.source_database] + tables,
                              text=True, encoding="utf-8", capture_output=True, timeout=30)
        if dump.returncode:
            raise RuntimeError("schema-only mysqldump failed")
        if re.search(r"^\s*(USE|CREATE DATABASE|INSERT INTO|REPLACE INTO)\b", dump.stdout, re.I | re.M):
            raise RuntimeError("unexpected database selection or data in schema dump")
        mysql(f"CREATE DATABASE `{isolated}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci")
        database_created = True
        mysql(dump.stdout, isolated)
        password = uuid.uuid4().hex + uuid.uuid4().hex
        mysql(f"CREATE USER '{isolated}'@'127.0.0.1' IDENTIFIED BY '{password}'")
        user_created = True
        mysql(f"GRANT SELECT,INSERT,UPDATE,DELETE ON `{isolated}`.* TO '{isolated}'@'127.0.0.1'")
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            port = listener.getsockname()[1]
        environment = {name: value for name, value in os.environ.items() if name in ("PATH", "LANG", "LC_ALL", "TZ", "JAVA_HOME")}
        environment.update({"DB_URL": f"jdbc:mysql://127.0.0.1:3306/{isolated}?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&connectTimeout=3000&socketTimeout=15000",
                            "DB_USERNAME": isolated, "DB_PASSWORD": password,
                            "JWT_SECRET": base64.b64encode(os.urandom(48)).decode(), "UPLOAD_DIR": str(work / "uploads")})
        environment.update(environment_overrides or {})
        java = shutil.which("java")
        release = subprocess.run([java, "-version"], capture_output=True, text=True, timeout=10)
        if 'version "17.' not in release.stderr:
            candidates = list(Path("/usr/lib/jvm").glob("java-17-openjdk-*/bin/java"))
            if not candidates:
                raise RuntimeError("JDK 17 not found")
            java = str(candidates[0])
        log = (work / "server.log").open("w", encoding="utf-8")
        process = subprocess.Popen(["runuser", "-u", "linli", "--", java, "-Xms64m", "-Xmx192m",
                                    "-Duser.timezone=Asia/Shanghai", "-jar", str(jar),
                                    "--spring.profiles.active=verify", "--server.address=127.0.0.1",
                                    f"--server.port={port}"], cwd=work, env=environment,
                                   stdout=log, stderr=subprocess.STDOUT)
        verifier = verifier_type(f"http://127.0.0.1:{port}/api/", sql=lambda sql: mysql(sql, isolated))
        result["checks"] = verifier.checks
        ready = False
        for _ in range(90):
            if process.poll() is not None:
                raise RuntimeError("isolated server exited; inspect server.log")
            try:
                health = verifier.ok("GET", "health")
                if health.get("database") == "UP" and health.get("schema") == "UP":
                    ready = True
                    break
            except (OSError, ValueError, AssertionError):
                pass
            time.sleep(1)
        if not ready:
            raise RuntimeError("isolated server did not become healthy")
        authenticated_user = subprocess.run(["mysql", "--protocol=tcp", "--host=127.0.0.1",
                                            "--user=" + isolated, "--batch", "--skip-column-names", isolated],
                                           input="SELECT DATABASE(), @@transaction_isolation;\n", text=True,
                                           capture_output=True, timeout=10,
                                           env={**os.environ, "MYSQL_PWD": password})
        if authenticated_user.returncode:
            raise RuntimeError("isolated account verification failed")
        result["isolatedConnection"] = authenticated_user.stdout.strip()

        def lock_probe(item, calls, race):
            holder = subprocess.Popen(["mysql", "--protocol=socket", "--batch", "--skip-column-names",
                                       "--unbuffered", isolated], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                      stderr=subprocess.DEVNULL, text=True)
            released = False
            try:
                holder.stdin.write(f"START TRANSACTION; SELECT id FROM items WHERE id={item} FOR UPDATE; SELECT 'LOCKED';\n")
                holder.stdin.flush()
                # Bound the handshake instead of blocking forever on a missing MySQL response.
                import concurrent.futures
                with concurrent.futures.ThreadPoolExecutor(max_workers=1) as pool:
                    handshake = pool.submit(lambda: (holder.stdout.readline().strip(), holder.stdout.readline().strip()))
                    try:
                        locked = handshake.result(timeout=10)
                    except concurrent.futures.TimeoutError:
                        holder.kill()
                        raise RuntimeError("lock-holder handshake timed out")
                if locked != (str(item), "LOCKED"):
                    raise RuntimeError("failed to establish row lock")

                def observe():
                    nonlocal released
                    try:
                        maximum = 0
                        for _ in range(30):
                            waiting = int(mysql("SELECT COUNT(DISTINCT w.REQUESTING_THREAD_ID) "
                                "FROM performance_schema.data_lock_waits w JOIN performance_schema.data_locks l "
                                "ON w.ENGINE=l.ENGINE AND w.REQUESTING_ENGINE_LOCK_ID=l.ENGINE_LOCK_ID "
                                f"WHERE l.OBJECT_SCHEMA='{isolated}' AND l.OBJECT_NAME='items'"))
                            maximum = max(maximum, waiting)
                            if maximum >= 2:
                                break
                            time.sleep(0.1)
                        result["observedIndependentWaitingConnections"] = maximum
                        if maximum < 2:
                            raise AssertionError("did not observe two independent MySQL connections waiting for the row")
                    finally:
                        holder.stdin.write("COMMIT;\nquit\n")
                        holder.stdin.flush()
                        released = True
                return race(calls, observe)
            finally:
                if not released and holder.poll() is None:
                    holder.kill()
                try:
                    holder.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    holder.kill()
                    holder.wait(timeout=5)
                holder.stdin.close()
                holder.stdout.close()
        verifier.lock_probe = lock_probe
        verifier.run()
        exit_code = 0
    except Exception as error:
        result["errorType"] = type(error).__name__
        # Errors are controlled messages and never contain SQL text, passwords or tokens.
        if isinstance(error, (RuntimeError, AssertionError)):
            result["error"] = str(error)
        print("FAIL: " + type(error).__name__, flush=True)
    finally:
        if process and process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=35)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=5)
        if log:
            log.close()
        for created, statement, label in (
                (database_created, f"DROP DATABASE `{isolated}`", "isolatedDatabase"),
                (user_created, f"DROP USER '{isolated}'@'127.0.0.1'", "isolatedUser")):
            if created:
                try:
                    mysql(statement)
                except Exception:
                    result["cleanupErrors"].append(label)
        result["passed"] = sum(c["result"] == "PASS" for c in result["checks"])
        result["success"] = exit_code == 0 and not result["cleanupErrors"]
        Path(args.output).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
        print("Result: " + str(Path(args.output).resolve()), flush=True)
        print("Temporary database/account cleaned: " + str(not result["cleanupErrors"]), flush=True)
    return 0 if result["success"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
