#!/usr/bin/env python3
"""Run deployed JAR against a disposable copy of MySQL schema, never production data."""
import argparse
import base64
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import socket
import subprocess
import tempfile
import time
import uuid
from pathlib import Path
from verify_week3 import Verification


BASE_TABLES = ("users", "images", "items", "borrows", "borrow_logs", "conversations", "messages")
TABLES = BASE_TABLES + ("chat_files",)


def check_schema(mysql, database, tables=TABLES):
    names = ",".join("'" + name + "'" for name in tables)
    engines = mysql(f"SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA='{database}' "
                    f"AND TABLE_NAME IN ({names}) AND ENGINE='InnoDB'")
    missing = set(tables) - set(engines.splitlines())
    if missing:
        raise RuntimeError("missing or non-InnoDB tables: " + ", ".join(sorted(missing)) +
                           ("; check 003_chat_attachments.sql" if "chat_files" in missing else ""))
    keys = {"borrows": ("uk_borrows_request", "borrower_id,request_id"),
            "conversations": ("uk_conv_item_borrower", "item_id,borrower_id"),
            "messages": ("uk_msg_client", "sender_id,client_msg_id")}
    if "chat_files" in tables:
        keys["chat_files"] = ("uk_chat_files_name", "file_name")
        # The current JAR reads every column below, so an unmigrated source must be rejected up front.
        for script, table, required in (
                ("004_profile_recovery_orders.sql", "users",
                 {"avatar_url", "bio", "security_question", "security_answer_hash",
                  "recovery_fails", "recovery_window_until", "token_version"}),
                ("004_profile_recovery_orders.sql", "borrows", {"owner_deleted", "borrower_deleted"}),
                ("003_chat_attachments.sql", "messages", {"type", "attachment_id", "payload"}),
                ("003_chat_attachments.sql", "chat_files",
                 {"file_id", "owner_id", "file_name", "original_name",
                  "mime_type", "size_bytes", "created_at"})):
            columns = mysql(f"SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='{database}' "
                            f"AND TABLE_NAME='{table}'")
            missing = required - set(columns.splitlines())
            if missing:
                raise RuntimeError(f"check {script}: {table} missing " + ", ".join(sorted(missing)))
    for table, (index, expected) in keys.items():
        actual = mysql("SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS "
                       f"WHERE TABLE_SCHEMA='{database}' AND TABLE_NAME='{table}' AND INDEX_NAME='{index}' AND NON_UNIQUE=0")
        if actual != expected:
            raise RuntimeError(f"missing or invalid unique index: {table}.{index}")
    return {"innodbTables": len(tables), "idempotencyUniqueKey": keys["borrows"][1],
            "uniqueKeys": [name for name, _ in keys.values()]}


def query(options, sql, database=None):
    command = ["mysql", *options, "--batch", "--skip-column-names", "--default-character-set=utf8mb4"]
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
    if os.name != "posix" or os.geteuid() != 0:
        parser.error("run on the Linux server using sudo python3 " + parser.prog)
    if not re.fullmatch(r"[A-Za-z0-9_]+", args.source_database):
        parser.error("invalid source database")
    for command in ("mysql", "mysqldump", "java", "runuser"):
        if not shutil.which(command):
            parser.error("missing command: " + command)
    expected_hash_file = Path(expected_hash_file) if expected_hash_file else Path(__file__).with_name("expected-jar-sha256.txt")
    jar = Path(args.jar).resolve(strict=True)
    if not expected_hash_file.is_file() or expected_hash_file.read_text().strip() != hashlib.sha256(jar.read_bytes()).hexdigest():
        parser.error(f"deployed JAR differs from the week-{week} artifact; stop and check deployment")
    return run_isolated(args, verifier_type, week, environment_overrides)


def run_isolated(args, verifier_type, week, environment_overrides, local_port=None):
    # The deployment CLI only accepts the local Unix socket. The Windows test launcher
    # supplies the random port of its own throwaway instance and never reads server.env.
    db_port = local_port or 3306
    options = (["--no-defaults", "--protocol=tcp", "--host=127.0.0.1", f"--port={db_port}", "--user=root"]
               if local_port else ["--protocol=socket"])

    def mysql(sql, database=None):
        return query(options, sql, database)

    jar = Path(args.jar).resolve(strict=True)
    isolated = f"linli_w{week}v_" + uuid.uuid4().hex[:12]
    actual_hash = hashlib.sha256(jar.read_bytes()).hexdigest()
    work = Path(tempfile.mkdtemp(prefix=f"linli-week{week}-verify-"))
    if not local_port:
        import pwd
        service_user = pwd.getpwnam("linli")
        work.chmod(0o750)
        os.chown(work, service_user.pw_uid, service_user.pw_gid)
    result = {"checkedAt": dt.datetime.now(dt.timezone.utc).isoformat(), "sourceDataModified": False,
              "environment": "local-temporary" if local_port else "deployment-host",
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
        # Only the original week-3 entry point ships a fixed, pre-attachment JAR hash.
        tables = BASE_TABLES if week == 3 else TABLES
        result["schema"] = check_schema(mysql, args.source_database, tables)
        dump = subprocess.run(["mysqldump", *options, "--no-data", "--no-tablespaces", "--skip-lock-tables",
                               "--skip-add-drop-table", "--skip-comments", "--skip-triggers",
                               "--set-gtid-purged=OFF", args.source_database, *tables],
                              text=True, encoding="utf-8", capture_output=True, timeout=30)
        if dump.returncode:
            raise RuntimeError("schema-only mysqldump failed")
        if re.search(r"^\s*(USE|CREATE DATABASE|INSERT INTO|REPLACE INTO)\b", dump.stdout, re.I | re.M):
            raise RuntimeError("unexpected database selection or data in schema dump")
        mysql(f"CREATE DATABASE `{isolated}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci")
        database_created = True
        mysql(dump.stdout, isolated)
        result["isolatedSchema"] = check_schema(mysql, isolated, tables)
        password = uuid.uuid4().hex + uuid.uuid4().hex
        mysql(f"CREATE USER '{isolated}'@'127.0.0.1' IDENTIFIED BY '{password}'")
        user_created = True
        mysql(f"GRANT SELECT,INSERT,UPDATE,DELETE ON `{isolated}`.* TO '{isolated}'@'127.0.0.1'")
        with socket.socket() as listener:
            listener.bind(("127.0.0.1", 0))
            port = listener.getsockname()[1]
        environment = {name: value for name, value in os.environ.items()
                       if name in ("PATH", "LANG", "LC_ALL", "TZ", "JAVA_HOME", "SYSTEMROOT", "TEMP", "TMP")}
        environment.update({"DB_URL": f"jdbc:mysql://127.0.0.1:{db_port}/{isolated}?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&connectTimeout=3000&socketTimeout=15000",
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
        launcher = [] if local_port else ["runuser", "-u", "linli", "--"]
        process = subprocess.Popen([*launcher, java, "-Xms64m", "-Xmx192m", "-Dfile.encoding=UTF-8",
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
        authenticated_user = subprocess.run(["mysql", "--no-defaults", "--protocol=tcp", "--host=127.0.0.1", f"--port={db_port}",
                                            "--user=" + isolated, "--batch", "--skip-column-names", isolated],
                                           input="SELECT DATABASE(), @@transaction_isolation;\n", text=True,
                                           capture_output=True, timeout=10,
                                           env={**os.environ, "MYSQL_PWD": password})
        if authenticated_user.returncode:
            raise RuntimeError("isolated account verification failed")
        result["isolatedConnection"] = authenticated_user.stdout.strip()

        def lock_probe(item, calls, race):
            holder = subprocess.Popen(["mysql", *options, "--batch", "--skip-column-names",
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
            print(result["error"], flush=True)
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
        # This is a new per-run directory. Keep server.log for diagnostics.
        if (work / "uploads").is_dir():
            try:
                shutil.rmtree(work / "uploads")
            except OSError:
                result["cleanupErrors"].append("temporaryUploads")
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
