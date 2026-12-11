package com.hbuf.idea.language.editor;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class HbufSqlMergerTest {
    private static final String GENERATED = "create table monitor_channel(id BIGINT) comment 'channel; name';\n";

    @Test
    public void appendThenRetryKeepsOneCreateStatement() {
        String existing = "-- earlier migration";
        CodeMerge first = HbufSqlMerger.merge(existing, GENERATED, "monitor.sql");
        assertEquals(1, first.changes().size());
        var append = first.changes().get(0);
        assertEquals(existing.length(), append.offset());
        assertEquals("\n" + GENERATED, append.text());

        CodeMerge retry = HbufSqlMerger.merge(existing + append.text(), GENERATED, "monitor.sql");
        assertTrue(retry.changes().isEmpty());
        assertTrue(retry.skipped().get(0).contains("monitor_channel"));
    }

    @Test
    public void conflictingDefinitionIsReported() {
        String existing = "CREATE TABLE IF NOT EXISTS `monitor_channel` (id INT);";
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> HbufSqlMerger.merge(existing, GENERATED, "monitor.sql"));
        assertTrue(error.getMessage().contains("monitor_channel"));
        assertTrue(error.getMessage().contains("monitor.sql"));
    }
}
