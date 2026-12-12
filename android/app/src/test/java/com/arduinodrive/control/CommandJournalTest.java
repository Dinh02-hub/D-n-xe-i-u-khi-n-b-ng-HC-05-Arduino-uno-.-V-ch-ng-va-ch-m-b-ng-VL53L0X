package com.arduinodrive.control;

import com.arduinodrive.control.CommandJournal.Entry;
import com.arduinodrive.control.CommandJournal.Type;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class CommandJournalTest {
    @Test public void onlyKeepsTheNewestHundredInChronologicalOrder() {
        CommandJournal journal = new CommandJournal();
        for (int i = 0; i < 120; i++) journal.append(Type.RX, "Entry " + i);
        List<Entry> entries = journal.snapshot();
        assertEquals(100, entries.size());
        assertEquals("Entry 20", entries.get(0).message);
        assertEquals("Entry 119", entries.get(99).message);
        assertEquals(Type.RX, entries.get(99).type);
        assertTrue(entries.get(99).timeMillis > 0);
        journal.clear();
        assertTrue(journal.snapshot().isEmpty());
        journal.append(Type.SYS, "After clearing");
        assertTrue(journal.snapshot().get(0).id > entries.get(99).id);
    }

    @Test public void repeatedDirectionsDoNotFloodTheJournal() {
        CommandJournal journal = new CommandJournal();
        ControlCommand forward = ControlCommand.of('F');
        assertTrue(journal.appendCommand(Type.TX, forward, "Forward"));
        journal.append(Type.RX, "Response");
        assertFalse(journal.appendCommand(Type.TX, forward, "Heartbeat"));
        assertTrue(journal.appendCommand(Type.TX, ControlCommand.stop(), "Stop"));
        assertTrue(journal.appendCommand(Type.TX, forward, "Forward again"));
        assertEquals(4, journal.snapshot().size());
    }
}
