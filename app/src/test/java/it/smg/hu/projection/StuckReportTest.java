package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class StuckReportTest {

    @Test
    public void aStatLineGivesTheThreadsNameAndState() {
        final String stat = "268 (AudioOut_1) S 1 114 0 0 -1 4194368 12 0 0 0 3 5 0 0 20 0 14 0 1650 46399488 1203";
        assertEquals("AudioOut_1", StuckReport.threadName(stat));
        assertEquals("S", StuckReport.threadState(stat));
        // A name with brackets and spaces of its own.
        final String odd = "301 (Binder (Thread) #2) D 1 114";
        assertEquals("Binder (Thread) #2", StuckReport.threadName(odd));
        assertEquals("D", StuckReport.threadState(odd));
    }

    @Test
    public void whatCannotBeReadIsAQuestionMark() {
        assertEquals("?", StuckReport.threadName(""));
        assertEquals("?", StuckReport.threadState(""));
        assertEquals("?", StuckReport.threadState("12 (x)"));
    }

    @Test
    public void aCommandLineEndsAtItsFirstNul() {
        assertEquals("/system/bin/mediaserver", StuckReport.firstWord("/system/bin/mediaserver\0"));
        assertEquals("system_server", StuckReport.firstWord("system_server\0\0\0"));
        assertEquals("/system/bin/IntrSndSvc", StuckReport.firstWord("/system/bin/IntrSndSvc\0-x\0"));
        assertEquals("", StuckReport.firstWord(""));
    }
}
