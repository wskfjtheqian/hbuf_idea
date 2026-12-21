package com.hbuf.idea.language.generator;

import com.hbuf.idea.language.psi.HbufFile;
import com.intellij.openapi.application.ReadAction;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.List;
import java.util.Map;
import java.util.Set;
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

            [db:]
            [ui:form="true"]
            data ConfigCron {
                uint32 execute_log_save_month = 1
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

    public void testKeylessDataGeneratesAllRequestedOperations() {
        var artifacts = generate("ConfigCron", null, null);
        String hbuf = artifacts.get("hbuf_server").content();
        String go = artifacts.get("go_server").content();
        String list = artifacts.get("vue_list").content();
        String info = artifacts.get("vue_info").content();
        String router = artifacts.get("vue_route").content();
        String sql = artifacts.get("sql").content();

        assertTrue(hbuf, hbuf.contains("ListConfigCronReq"));
        assertTrue(hbuf, hbuf.contains("AddConfigCronReq"));
        assertTrue(hbuf, hbuf.contains("ExportConfigCronReq:ListConfigCron"));
        for (String operation : List.of("Get", "Set", "Del", "Status")) {
            String method = operation + "ConfigCron";
            assertTrue(hbuf, hbuf.contains("data " + method + "Req"));
            assertTrue(go, go.contains("func (s *Server) " + method + "("));
            assertTrue(go, go.contains("errors.New(\"" + method + " is not implemented\")"));
        }

        var generated = myFixture.configureByText("generated.hbuf", hbuf);
        assertNull(hbuf, ReadAction.compute(() -> PsiTreeUtil.findChildOfType(generated, PsiErrorElement.class)));
        assertFalse(hbuf, hbuf.contains("[db:where="));
        assertFalse(hbuf, hbuf.contains("; del="));
        assertFalse(hbuf, hbuf.contains("; set="));
        assertFalse(hbuf, hbuf.contains("[db:set="));
        for (String databaseMethod : List.of(".DbGet(", ".DbUpdateChange(", ".DbDel(", ".DbSet(")) {
            assertFalse(go, go.contains(databaseMethod));
        }

        assertTrue(list, list.contains("mgExportConfigCron"));
        assertFalse(list, list.contains("query.value.orderDesc ="));
        assertFalse(list, list.contains("mgDelConfigCron("));
        assertFalse(list, list.contains("mgStatusConfigCron("));
        assertTrue(info, info.contains("new MgGetConfigCronReq()"));
        assertTrue(info, info.contains("new MgSetConfigCronReq()"));
        assertFalse(info, info.contains("params.id"));
        assertTrue(router, router.contains("path: 'info',"));
        assertFalse(router, router.contains(":id"));
        assertTrue(sql, sql.startsWith("create table config_cron("));
        assertFalse(sql, sql.contains("primary key"));
        assertFalse(artifacts.containsKey("hbuf_id"));

        for (var artifact : artifacts.values()) {
            String content = artifact.content();
            assertFalse(content, content.contains("${db"));
        }
    }

    public void testKeylessDataCanGenerateCustomOperations() {
        var targets = List.of("hbuf_server", "go_server", "sql");
        var operations = List.of("get", "set");
        var builtin = generate("ConfigCron", targets, operations);
        assertEquals(Set.copyOf(targets), builtin.keySet());

        var source = (HbufFile) myFixture.configureByText("monitor.hbuf", MONITOR);
        var custom = Map.of("hbuf_server", "$dataName get=$genGet set=$genSet key=$hasDbKey");
        var artifacts = ReadAction.compute(
                () -> HbufCodeGenerator.generate(source, "ConfigCron", targets, operations, custom));
        assertEquals(targets, artifacts.stream().map(HbufCodeGenerator.Artifact::kind).toList());
        assertEquals("ConfigCron get=true set=true key=false", artifacts.getFirst().content());
    }

    public void testKeylessDataCanGenerateStandalonePermissions() {
        var artifacts = generate("ConfigCron", List.of("hbuf_power"), List.of("get", "set"));
        String permissions = artifacts.get("hbuf_power").content();
        assertTrue(permissions, permissions.contains("getConfigCron"));
        assertTrue(permissions, permissions.contains("setConfigCron"));
    }

    public void testImportedEnumPrimaryKeyAcrossArtifacts() {
        myFixture.addFileToProject("public.hbuf", """
                enum Areas {
                    // 美国
                    usa = 1
                }
                """);
        var source = (HbufFile) myFixture.addFileToProject("address.hbuf", """
                package go = "address"
                import "public.hbuf"

                data AreasInfo {
                    [db:name="id"; key="true"]
                    Areas? areas_id = 1
                }
                """);

        var artifacts = generate(source, "AreasInfo",
                List.of("hbuf_server", "hbuf_id", "go_server", "vue_list", "vue_info"), null);
        String hbuf = artifacts.get("hbuf_server").content();
        String go = artifacts.get("go_server").content();
        String list = artifacts.get("vue_list").content();
        String info = artifacts.get("vue_info").content();
        assertTrue(hbuf, hbuf.contains("Areas areas_id = 1"));
        assertTrue(hbuf, hbuf.contains("Areas[] in_areas_ids = 1"));
        assertTrue(hbuf, hbuf.contains("Areas[]? in_areas_ids = 1"));
        assertTrue(go, go.contains("AreasId: &req.AreasId"));
        assertFalse(go, go.contains("NextId(ctx)"));
        assertFalse(artifacts.containsKey("hbuf_id"));
        assertTrue(list, list.contains("const id = info.areasId?.value"));
        assertTrue(list, list.contains("id: String(id)"));
        assertTrue(info, info.contains("MgGetAreasInfoReq.fromMap({\"areas_id\": router.currentRoute.value.params.id}, \"\")"));

        String sql = generate(source, "AreasInfo", List.of("sql"), List.of()).get("sql").content();
        assertTrue(sql, sql.contains("id INT NOT NULL DEFAULT 0"));
        assertTrue(sql, sql.contains("1=美国"));
        assertTrue(sql, sql.contains("primary key (id)"));
        assertTrue(source.getText().contains("Areas? areas_id = 1"));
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
        return generate(source, name, targets, operations);
    }

    private Map<String, HbufCodeGenerator.Artifact> generate(HbufFile source, String name, List<String> targets,
                                                          List<String> operations) {
        List<HbufCodeGenerator.Artifact> artifacts = ReadAction.compute(
                () -> HbufCodeGenerator.generate(source, name, targets, operations));
        return artifacts.stream().collect(Collectors.toMap(HbufCodeGenerator.Artifact::kind, Function.identity()));
    }
}
