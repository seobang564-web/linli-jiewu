package com.linlijiewu.server;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * 004 只能在 MySQL 上执行，H2 跑不了 PREPARE。这里核对文本：每一列都有各自的存在检查，
 * 且与完整建表脚本、部署脚本的字段核验一致，避免新增列时漏改其中一处。
 */
class MigrationConsistencyTest {
    private static final Pattern STEP = Pattern.compile("TABLE_NAME = '(\\w+)' AND COLUMN_NAME = '(\\w+)'\\) = 0,\\s*"
            + "'ALTER TABLE (\\w+) ADD COLUMN (\\w+) (.+?)',\\n");

    @Test void everyColumnIsCheckedOnItsOwnAndMatchesTheFullSchema() throws Exception {
        String migration = read("docs/migrations/004_profile_recovery_orders.sql");
        String schema = read("docs/数据库设计.sql"), deploy = read("server/deploy/deploy.sh");
        var steps = STEP.matcher(migration);
        int count = 0;
        while (steps.find()) {
            count++;
            String table = steps.group(1), column = steps.group(2);
            assertThat(steps.group(3)).isEqualTo(table);
            assertThat(steps.group(4)).isEqualTo(column);
            int start = schema.indexOf("CREATE TABLE " + table + " (");
            String definition = schema.substring(start, schema.indexOf("ENGINE=InnoDB", start)).replaceAll(" +", " ");
            assertThat(definition).contains(" " + column + " " + steps.group(5).replace("''", "'"));
            assertThat(deploy).containsPattern("\\b" + column + "\\b");
        }
        assertThat(count).isEqualTo(9).isEqualTo(migration.split("ADD COLUMN \\w+ [A-Z]", -1).length - 1);
    }

    private static String read(String path) throws Exception {
        return Files.readString(Path.of("..", path.split("/"))).replace("\r\n", "\n");
    }
}
