package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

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

    @Test
    public void ofTheWaitingCallsOnlyWhatSaysSomethingIsKept() {
        // As the kernel of the head unit (3.1) writes it: processes with nothing out, buffers, and the calls.
        final String text = "binder transactions:\n"
                + "proc 2053\n"
                + "  thread 2060: l 10\n"
                + "    outgoing transaction 5120: e7a41200 from 2053:2060 to 114:300 code 5 flags 10 pri 0 r1 node 318 size 60:0 data f0a00028\n"
                + "  buffer 5120: f0a00028 size 60:0 active\n"
                + "proc 162\n"
                + "proc 114\n"
                + "  thread 300: l 01\n"
                + "    incoming transaction 5120: e7a41200 from 2053:2060 to 114:300 code 5 flags 10 pri 0 r1 node 318 size 60:0 data f0a00028\n"
                + "    outgoing transaction 5121: e7a41300 from 114:300 to 162:240 code 1 flags 10 pri 0 r1 node 77 size 40:0 data f0b00028\n"
                + "  thread 301: l 00\n"
                + "proc 275\n";
        final List<String> lines = StuckReport.waitingCalls(text, 50);
        assertEquals(Arrays.asList(
                "proc 2053",
                "thread 2060: l 10",
                "outgoing transaction 5120: e7a41200 from 2053:2060 to 114:300 code 5 flags 10 pri 0 r1 node 318 size 60:0 data f0a00028",
                "proc 114",
                "thread 300: l 01",
                "incoming transaction 5120: e7a41200 from 2053:2060 to 114:300 code 5 flags 10 pri 0 r1 node 318 size 60:0 data f0a00028",
                "outgoing transaction 5121: e7a41300 from 114:300 to 162:240 code 1 flags 10 pri 0 r1 node 77 size 40:0 data f0b00028"),
                lines);
    }

    @Test
    public void theWaitingCallsStopAtTheirLimitAndSaySo() {
        final StringBuilder text = new StringBuilder("binder transactions:\nproc 1\n  thread 2: l 10\n");
        for (int i = 0; i < 40; i++) {
            text.append("    outgoing transaction ").append(i).append(": x from 1:2 to 3:4 code 1\n");
        }
        final List<String> lines = StuckReport.waitingCalls(text.toString(), 10);
        assertEquals(11, lines.size());
        assertEquals("... more than 10 lines", lines.get(10));
        assertTrue(StuckReport.waitingCalls("", 10).isEmpty());
        assertTrue(StuckReport.waitingCalls(null, 10).isEmpty());
        assertTrue(StuckReport.waitingCalls("binder transactions:\nproc 1\nproc 2\n", 10).isEmpty());
    }
}
