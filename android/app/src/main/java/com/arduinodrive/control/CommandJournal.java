package com.arduinodrive.control;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Nhật ký trong bộ nhớ, chỉ được đọc và cập nhật trên luồng giao diện. */
public final class CommandJournal {
    public enum Type { TX, RX, SYS, ERROR }

    public static final class Entry {
        public final long id;
        public final long timeMillis;
        public final Type type;
        public final String message;

        private Entry(long id, long timeMillis, Type type, String message) {
            this.id = id;
            this.timeMillis = timeMillis;
            this.type = type;
            this.message = message;
        }
    }

    private static final int CAPACITY = 100;
    private final ArrayDeque<Entry> entries = new ArrayDeque<>(CAPACITY);
    private long nextId;
    private char lastMotion = 'S';

    public void append(Type type, String message) {
        if (entries.size() == CAPACITY) entries.removeFirst();
        entries.addLast(new Entry(nextId++, System.currentTimeMillis(), type, message));
    }

    public boolean appendCommand(Type type, ControlCommand command, String message) {
        if (command.value != 'S' && command.value == lastMotion) return false;
        lastMotion = command.value;
        append(type, message);
        return true;
    }

    public List<Entry> snapshot() {
        return new ArrayList<>(entries);
    }

    public void clear() {
        entries.clear();
    }
}
