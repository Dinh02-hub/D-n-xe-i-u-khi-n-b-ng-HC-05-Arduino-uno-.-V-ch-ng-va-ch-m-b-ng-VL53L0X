package com.arduinodrive.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;
import com.arduinodrive.R;
import com.arduinodrive.control.CommandJournal.Entry;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class CommandJournalAdapter extends BaseAdapter {
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private List<Entry> entries = Collections.emptyList();

    void submit(List<Entry> entries) {
        this.entries = entries;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return entries.size(); }
    @Override public Entry getItem(int position) { return entries.get(position); }
    @Override public long getItemId(int position) { return getItem(position).id; }
    @Override public boolean hasStableIds() { return true; }

    @Override public View getView(int position, View recycled, ViewGroup parent) {
        View row = recycled != null ? recycled : LayoutInflater.from(parent.getContext())
                .inflate(R.layout.row_command_journal, parent, false);
        Entry entry = getItem(position);
        ((TextView) row.findViewById(R.id.journalTime)).setText(clock.format(new Date(entry.timeMillis)));
        ((TextView) row.findViewById(R.id.journalType)).setText(entry.type.name());
        ((TextView) row.findViewById(R.id.journalMessage)).setText(entry.message);
        return row;
    }
}
