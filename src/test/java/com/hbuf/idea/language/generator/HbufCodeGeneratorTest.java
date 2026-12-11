package com.hbuf.idea.language.generator;

import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class HbufCodeGeneratorTest extends BasePlatformTestCase {
    private static final String MONITOR = """
            package go = "monitor"

            // 监控渠道
            data MonitorChannel {
                [db:name="id"; key="true"]
                string? channel_key = 1

                // 推送平台
                [db:]
                MonitorProvider? provider = 2
            }

            enum MonitorProvider {
                // 机器人平台
                telegram = 1
            }

            data Response {
                string message = 1
            }

            [db:name="_monitor_channel"]
            data LegacyMonitorChannel {
                [db:name="_id"; key="true"]
                int64 id = 1
            }

            [db:name="_ops.`__monitor_channel`"]
            data QualifiedMonitorChannel {
                [db:key="true"] int64 id = 1
            }

            [db:name="_ops.monitor_channel"]
            data ExistingMonitorChannel {
                [db:key="true"] int64 id = 1
            }

            [db:name="__"]
            data FallbackMonitorChannel {
                [db:key="true"] int64 id = 1
            }
            """;

    public void testExportGeneratesItsQueryBaseWithoutListEndpoint() {
        var artifacts = generate("MonitorChannel", List.of("hbuf_server", "hbuf_power"), List.of("export"));
        String server = artifacts.get("hbuf_server").content();
        assertTrue(server, server.contains("data ListMonitorChannel:"));
        assertTrue(server, server.contains("data ExportMonitorChannelReq:ListMonitorChannel"));
        assertFalse(server, server.contains("data ListMonitorChannelReq"));
        String power = artifacts.get("hbuf_power").content();
        assertFalse(power, power.contains("listMonitorChannel"));
    }

    public void testListAndAddShareAnExistingRouteWithoutGet() {
        var artifacts = generate("MonitorChannel", List.of("vue_list", "vue_info", "vue_route"), List.of("list", "add"));
        String list = artifacts.get("vue_list").content();
        String info = artifacts.get("vue_info").content();
        String router = artifacts.get("vue_route").content();
        for (String produced : List.of(list, router)) {
            assertTrue(produced, produced.contains("nav.monitorChannel.create"));
            assertFalse(produced, produced.contains("nav.monitorChannel.get"));
        }
        assertFalse(info, info.contains("MgGetMonitorChannelReq"));
        assertFalse(info, info.contains("import {ref} from"));
        assertFalse(list, list.contains("MgDelMonitorChannelReq"));
        assertFalse(list, list.contains("MgStatusMonitorChannelReq"));
    }

    public void testTypedKeyInHbufVueAndSql() {
        var artifacts = generate("MonitorChannel", List.of("hbuf_server", "vue_info", "sql"), List.of("get", "set"));
        String hbuf = artifacts.get("hbuf_server").content();
        String vue = artifacts.get("vue_info").content();
        String sql = artifacts.get("sql").content();
        assertTrue(hbuf, hbuf.contains("string channel_key = 1"));
        assertFalse(hbuf, hbuf.contains("int64 channel_key"));
        assertTrue(vue, vue.contains("req.channelKey = String("));
        assertFalse(vue, vue.contains("BigInt(current.id"));
        assertTrue(vue, vue.contains("const {t} = useLocale()"));
        assertTrue(sql, sql.startsWith("create table monitor_channel("));
        assertTrue(sql, sql.contains("primary key (id)"));
        assertTrue(sql, sql.contains("provider INT NOT NULL DEFAULT 0"));
        assertTrue(sql, sql.contains("1=机器人平台"));
    }

    public void testTargetsThatRequirePrimaryKeyRejectMissingKey() {
        String sql = generate("Response", List.of("sql"), List.of()).get("sql").content();
        assertFalse(sql, sql.contains("primary key"));
        try {
            generate("Response", List.of("hbuf_server"), List.of("get"));
            fail("Expected a diagnostic for Get without a declared database key");
        } catch (IllegalArgumentException error) {
            assertTrue(error.getMessage(), error.getMessage().contains("Response"));
        }
    }

    public void testSqlStripsLeadingUnderscoresFromTheTableNameOnly() {
        String sql = generate("LegacyMonitorChannel", List.of("sql"), List.of()).get("sql").content();
        assertTrue(sql, sql.startsWith("create table monitor_channel("));
        assertTrue(sql, sql.contains("primary key (_id)"));

        String qualified = generate("QualifiedMonitorChannel", List.of("sql"), List.of()).get("sql").content();
        assertTrue(qualified, qualified.startsWith("create table _ops.`monitor_channel`("));

        String existing = generate("ExistingMonitorChannel", List.of("sql"), List.of()).get("sql").content();
        assertTrue(existing, existing.startsWith("create table _ops.monitor_channel("));

        String fallback = generate("FallbackMonitorChannel", List.of("sql"), List.of()).get("sql").content();
        assertTrue(fallback, fallback.startsWith("create table fallback_monitor_channel("));
    }

    private Map<String, HbufCodeGenerator.Artifact> generate(String name, List<String> targets, List<String> operations) {
        var source = (HbufFile) myFixture.configureByText("monitor.hbuf", MONITOR);
        List<HbufCodeGenerator.Artifact> artifacts = ReadAction.compute(
                () -> HbufCodeGenerator.generate(source, name, targets, operations));
        return artifacts.stream().collect(Collectors.toMap(HbufCodeGenerator.Artifact::kind, Function.identity()));
    }
}
