package com.markoutte.textviewer;

import android.content.Context;
import android.text.format.DateUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import java.util.List;

/** List adapter for the recent files screen. */
final class RecentAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<RecentEntry> entries;

    RecentAdapter(Context context, List<RecentEntry> entries) {
        this.inflater = LayoutInflater.from(context);
        this.entries = entries;
    }

    @Override
    public int getCount() {
        return entries.size();
    }

    @Override
    public RecentEntry getItem(int position) {
        return entries.get(position);
    }

    @Override
    public long getItemId(int position) {
        return entries.get(position).id.hashCode();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = inflater.inflate(R.layout.item_recent, parent, false);
            ViewHolder holder = new ViewHolder();
            holder.name = view.findViewById(R.id.recent_name);
            holder.meta = view.findViewById(R.id.recent_meta);
            view.setTag(holder);
        }
        ViewHolder holder = (ViewHolder) view.getTag();
        RecentEntry entry = entries.get(position);
        holder.name.setText(entry.name);

        StringBuilder meta = new StringBuilder();
        long elapsed = System.currentTimeMillis() - entry.time;
        if (elapsed < 60_000L) {
            meta.append(view.getContext().getString(R.string.just_now));
        } else {
            meta.append(DateUtils.getRelativeTimeSpanString(entry.time, System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE));
        }
        if (entry.size > 0) {
            meta.append(" · ").append(Util.formatBytes(entry.size));
        }
        if (entry.uri == null) {
            meta.append(" · shared text");
        }
        holder.meta.setText(meta);
        return view;
    }

    private static final class ViewHolder {
        TextView name;
        TextView meta;
    }
}
