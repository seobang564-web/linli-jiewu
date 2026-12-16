#!/usr/bin/env bash
set -Eeuo pipefail

if [[ ${EUID} -ne 0 ]]; then
    echo '请在服务器终端使用 sudo bash deploy.sh 运行。' >&2
    exit 1
fi
if [[ $# -gt 1 || ($# -eq 1 && "${1:-}" != '--configure') ]]; then
    echo '用法：sudo bash deploy.sh [--configure]' >&2
    exit 1
fi

package_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
cd -- "$package_dir"
sha256sum --check SHA256SUMS

for tool in python3 openssl curl systemctl mysql; do
    if ! command -v "$tool" >/dev/null; then
        echo "缺少 $tool；请先安装对应 Ubuntu 软件包。" >&2
        exit 1
    fi
done
java_bin="/usr/lib/jvm/java-17-openjdk-$(dpkg --print-architecture)/bin/java"
if [[ ! -x "$java_bin" ]] || ! "$java_bin" -version 2>&1 | grep -q 'version "17\.'; then
    echo '请先执行 sudo apt update && sudo apt install -y openjdk-17-jre-headless。' >&2
    exit 1
fi
if ! systemctl is-active --quiet mysql; then
    echo 'MySQL 尚未运行，请先检查 sudo systemctl status mysql。' >&2
    exit 1
fi

# Validate the additive migration before replacing the running application's JAR.
if ! mysql --batch --skip-column-names -e \
    'SELECT image_id, owner_id, file_name, size_bytes, created_at FROM linli_jiewu.images LIMIT 0' >/dev/null; then
    echo '图片表未就绪或当前 root 无法通过 MySQL socket 核验。请先执行 sudo mysql < 002_images.sql，并确认数据库访问权限。现有 JAR 未替换。' >&2
    exit 1
fi

# Weeks 3/4 use the original borrow and chat tables; reject partial schemas before replacing the JAR.
if ! mysql --batch --skip-column-names -e \
    'SELECT id, item_id, owner_id, borrower_id, conversation_id, status, due_at, expires_at, note, cancel_type, cancel_reason, request_id, item_snapshot, created_at, updated_at FROM linli_jiewu.borrows LIMIT 0;
     SELECT id, borrow_id, actor_id, from_status, to_status, reason, created_at FROM linli_jiewu.borrow_logs LIMIT 0;
     SELECT id, active_borrow_id, status FROM linli_jiewu.items LIMIT 0;
     SELECT id, item_id, owner_id, borrower_id, last_message, last_message_at, owner_unread, borrower_unread, created_at FROM linli_jiewu.conversations LIMIT 0;
     SELECT id, conversation_id, sender_id, content, client_msg_id, created_at FROM linli_jiewu.messages LIMIT 0' >/dev/null; then
    echo '借还或聊天表字段未就绪。请按 docs/数据库设计.sql 核对已有表；不要清库或重复执行整份建表脚本。现有 JAR 未替换。' >&2
    exit 1
fi
# v0.6 chat attachments: new message columns and chat_files table (docs/migrations/003_chat_attachments.sql).
if ! mysql --batch --skip-column-names -e \
    'SELECT type, attachment_id, payload FROM linli_jiewu.messages LIMIT 0;
     SELECT file_id, owner_id, file_name, original_name, mime_type, size_bytes, created_at FROM linli_jiewu.chat_files LIMIT 0' >/dev/null; then
    echo '聊天附件字段未就绪。请先执行 sudo mysql < 003_chat_attachments.sql（可重复执行，不清空数据）。现有 JAR 未替换。' >&2
    exit 1
fi
# v0.7 profile, recovery and order hiding columns (docs/migrations/004_profile_recovery_orders.sql).
if ! mysql --batch --skip-column-names -e \
    'SELECT avatar_url, bio, security_question, security_answer_hash, recovery_fails, recovery_window_until, token_version FROM linli_jiewu.users LIMIT 0;
     SELECT owner_deleted, borrower_deleted FROM linli_jiewu.borrows LIMIT 0' >/dev/null; then
    echo '资料、密保或订单删除字段未就绪。请先执行 sudo mysql < 004_profile_recovery_orders.sql（可重复执行，不清空数据）。现有 JAR 未替换。' >&2
    exit 1
fi
borrow_key=$(mysql --batch --skip-column-names -e \
    "SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'borrows' AND INDEX_NAME = 'uk_borrows_request' AND NON_UNIQUE = 0")
transactional_tables=$(mysql --batch --skip-column-names -e \
    "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA = 'linli_jiewu'
     AND TABLE_NAME IN ('users', 'images', 'items', 'borrows', 'borrow_logs', 'conversations', 'messages', 'chat_files') AND ENGINE = 'InnoDB'")
conversation_key=$(mysql --batch --skip-column-names -e \
    "SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'conversations' AND INDEX_NAME = 'uk_conv_item_borrower' AND NON_UNIQUE = 0")
message_key=$(mysql --batch --skip-column-names -e \
    "SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'messages' AND INDEX_NAME = 'uk_msg_client' AND NON_UNIQUE = 0")
file_key=$(mysql --batch --skip-column-names -e \
    "SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS
     WHERE TABLE_SCHEMA = 'linli_jiewu' AND TABLE_NAME = 'chat_files' AND INDEX_NAME = 'uk_chat_files_name' AND NON_UNIQUE = 0")
if [[ "$borrow_key" != 'borrower_id,request_id' || "$conversation_key" != 'item_id,borrower_id' || "$message_key" != 'sender_id,client_msg_id' || "$file_key" != 'file_name' || "$transactional_tables" != '8' ]]; then
    echo '借还/聊天唯一键或 InnoDB 引擎不符合约定，现有 JAR 未替换。请先核对数据库结构。' >&2
    exit 1
fi

if ! id linli >/dev/null 2>&1; then
    adduser --system --group --no-create-home linli
fi
install -d -o root -g root -m 755 /opt/linli
install -d -o linli -g linli -m 750 /opt/linli/uploads
install -d -o root -g root -m 700 /etc/linli

if [[ ! -f /etc/linli/server.env || "${1:-}" == '--configure' ]]; then
    IFS= read -r -s -p '请输入 MySQL 用户 linli 的密码（输入不显示）：' database_password </dev/tty
    printf '\n' >/dev/tty
    if [[ -z "$database_password" ]]; then
        echo '数据库密码不能为空。' >&2
        exit 1
    fi
    jwt_secret=$(openssl rand -base64 48 | tr -d '\n')
    if [[ -f /etc/linli/server.env ]]; then
        cp --preserve=mode,ownership /etc/linli/server.env /etc/linli/server.env.previous
    fi
    DB_PASSWORD="$database_password" JWT_SECRET="$jwt_secret" python3 - <<'PY'
import os
from pathlib import Path

def quoted(value):
    return '"' + value.replace('\\', '\\\\').replace('"', '\\"') + '"'

values = {
    'DB_USERNAME': 'linli',
    'DB_PASSWORD': os.environ['DB_PASSWORD'],
    'JWT_SECRET': os.environ['JWT_SECRET'],
    'UPLOAD_DIR': '/opt/linli/uploads',
}
path = Path('/etc/linli/server.env')
descriptor = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
with os.fdopen(descriptor, 'w', encoding='utf-8') as output:
    for key, value in values.items():
        output.write(f'{key}={quoted(value)}\n')
os.chmod(path, 0o600)
PY
    unset database_password jwt_secret
else
    echo '沿用已有环境配置；如需修改数据库密码，使用 --configure 参数重新运行。'
fi

if [[ -f /opt/linli/app.jar ]]; then
    cp --preserve=mode,ownership /opt/linli/app.jar /opt/linli/app.jar.previous
fi
install -o root -g linli -m 640 app.jar /opt/linli/app.jar
if [[ ! -f /opt/linli/application-prod.yml ]]; then
    install -o root -g linli -m 640 application-prod.yml /opt/linli/application-prod.yml
fi
chown root:linli /opt/linli/application-prod.yml
chmod 640 /opt/linli/application-prod.yml
sed "s|/usr/bin/java|$java_bin|g" linli.service > /etc/systemd/system/linli.service
chmod 644 /etc/systemd/system/linli.service
systemctl daemon-reload
systemctl enable linli
systemctl restart linli

hello_ready=false
for attempt in $(seq 1 30); do
    if curl --fail --silent --max-time 2 http://127.0.0.1:8080/api/hello >/dev/null; then
        hello_ready=true
        break
    fi
    sleep 1
done
if [[ "$hello_ready" != true ]]; then
    echo '服务尚未正常响应，请执行 sudo journalctl -u linli -n 80 --no-pager。' >&2
    exit 1
fi
echo 'Hello 接口：'
curl --fail --silent --show-error --max-time 8 http://127.0.0.1:8080/api/hello
printf '\n数据库健康检查：\n'
if ! curl --fail-with-body --silent --show-error --max-time 8 http://127.0.0.1:8080/api/health; then
    printf '\n数据库检查失败：确认 linli 的密码、权限和八张表（含 images 与 chat_files）。无需重新建表。\n' >&2
    exit 1
fi
printf '\n部署成功。还需从本机验证公网访问，并在腾讯云防火墙放行 TCP 8080。\n'
