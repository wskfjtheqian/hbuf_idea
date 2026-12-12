package com.hbuf.idea.language;

import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;

import java.util.Comparator;
import java.util.List;

public class HbufAnnotationReferenceHighlightingTest extends BasePlatformTestCase {
    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.addFileToProject("declarations.hbuf", """
                data MonitorChannel {}

                enum ErrorCode {
                    monitorChannelCredentialRequired = 1
                }

                enum AdminPower {
                    delMonitorChannel = 1
                    listMonitorChannel = 2
                }

                server MonitorServer {
                    MonitorChannel DelMonitorChannel(MonitorChannel request) = 1
                }
                """);
    }

    public void testValidAnnotationValuesCanReferenceAnotherFile() {
        assertEmpty(errorRanges("""
                [db:table="MonitorChannel"; set="self"]
                data MonitorRequest {
                    [verify:format="ErrorCode.monitorChannelCredentialRequired"]
                    string credential = 1
                }

                [db:table=""; set="self"]
                data LocalRequest {}

                server MonitorAdmin {
                    [tag:auth="manageApi"; power="AdminPower.delMonitorChannel", "AdminPower.listMonitorChannel"; log="删除监控渠道配置"]
                    [bind:value="MonitorServer.DelMonitorChannel"]
                    MonitorChannel DeleteChannel(MonitorRequest request) = 1
                }
                """));
    }

    public void testMissingAnnotationTargetsUnderlineOnlyTheUnresolvedIdentifier() {
        assertEquals(List.of("MissingTable", "MissingErrorCode", "unknownCredentialError", "MissingPower",
                "unknownPermission", "MissingServer", "UnknownMethod"), errorRanges("""
                [db:table="MissingTable"; set="self"]
                data MonitorRequest {
                    [verify:format="MissingErrorCode.monitorChannelCredentialRequired"]
                    string credential = 1
                    [verify:format="ErrorCode.unknownCredentialError"]
                    string token = 2
                }

                server MonitorAdmin {
                    [tag:auth="manageApi"; power="MissingPower.delMonitorChannel", "AdminPower.unknownPermission"; log="删除监控渠道配置"]
                    [bind:value="MissingServer.DelMonitorChannel"]
                    MonitorChannel DeleteChannel(MonitorRequest request) = 1

                    [bind:value="MonitorServer.UnknownMethod"]
                    MonitorChannel ListChannels(MonitorRequest request) = 2
                }
                """));
    }

    public void testMalformedAnnotationTargetsAreReported() {
        assertEquals(List.of("Monitor Channel", "ErrorCode.", "AdminPower..delMonitorChannel", "\"\""), errorRanges("""
                [db:table="Monitor Channel"; set="self"]
                data MonitorRequest {
                    [verify:format="ErrorCode."]
                    string credential = 1
                }

                server MonitorAdmin {
                    [tag:auth="manageApi"; power="AdminPower..delMonitorChannel"; log="删除监控渠道配置"]
                    [bind:value=""]
                    MonitorChannel DeleteChannel(MonitorRequest request) = 1
                }
                """));
    }

    private List<String> errorRanges(String source) {
        myFixture.configureByText("annotations.hbuf", source);
        return myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
                .sorted(Comparator.comparingInt(info -> info.getStartOffset()))
                .map(info -> source.substring(info.getStartOffset(), info.getEndOffset()))
                .toList();
    }
}
