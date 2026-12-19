package com.markoutte.textviewer;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A reminder stored as a plain .txt file named "text (yyyy-MM-dd[ HH:mm])". */
final class Reminder {
    static final String EXTENSION = ".txt";
    private static final Pattern NAME_PATTERN = Pattern.compile(
            "^(.*) \\((\\d{4}-\\d{2}-\\d{2})(?: (\\d{2}:\\d{2}))?\\)(?: \\((\\d+)\\))?$");

    final String text;
    final String date;
    final String time;
    final long triggerAt;

    Reminder(String text, String date, String time, long triggerAt) {
        this.text = text;
        this.date = date;
        this.time = time == null ? "" : time;
        this.triggerAt = triggerAt;
    }

    static Reminder parse(File file) {
        if (file == null || !file.isFile()) return null;
        String name = file.getName();
        if (!name.toLowerCase(Locale.US).endsWith(EXTENSION)) return null;
        String base = name.substring(0, name.length() - EXTENSION.length());
        Reminder reminder = parseText(base);
        if (reminder != null) return reminder;
        String content = NoteStore.read(file).trim();
        if (content.isEmpty() || content.indexOf('\n') >= 0) return null;
        return parseText(content);
    }

    static Reminder parseText(String raw) {
        if (raw == null) return null;
        Matcher matcher = NAME_PATTERN.matcher(raw.trim());
        if (!matcher.matches()) return null;
        String text = matcher.group(1) == null ? "" : matcher.group(1).trim();
        String date = matcher.group(2);
        String time = matcher.group(3) == null ? "" : matcher.group(3);
        if (text.isEmpty()) return null;
        long trigger = toMillis(date, time);
        if (trigger <= 0L) return null;
        return new Reminder(text, date, time, trigger);
    }

    static boolean isReminderFile(File file) {
        return parse(file) != null;
    }

    static String fileBase(String text, String date, String time) {
        String suffix = date + (time == null || time.isEmpty() ? "" : " " + time);
        return text + " (" + suffix + ")";
    }

    static String content(String text, String date, String time) {
        return fileBase(text, date, time);
    }

    static String formatDue(Reminder reminder) {
        if (reminder == null) return "";
        return reminder.date + (reminder.time.isEmpty() ? "" : " " + reminder.time);
    }

    /** Alarm time: the selected time, or 09:00 when no notification time was set. */
    static long alarmMillis(Reminder reminder) {
        if (reminder == null) return 0L;
        if (!reminder.time.isEmpty()) return reminder.triggerAt;
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            parser.setLenient(false);
            Date parsed = parser.parse(reminder.date);
            if (parsed == null) return 0L;
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(parsed);
            calendar.set(Calendar.HOUR_OF_DAY, 9);
            calendar.set(Calendar.MINUTE, 0);
            calendar.set(Calendar.SECOND, 0);
            calendar.set(Calendar.MILLISECOND, 0);
            return calendar.getTimeInMillis();
        } catch (Exception ignored) {
            return 0L;
        }
    }

    static Calendar calendarFor(Reminder reminder) {
        Calendar calendar = Calendar.getInstance();
        if (reminder == null) {
            calendar.set(Calendar.HOUR_OF_DAY, 9);
            calendar.set(Calendar.MINUTE, 0);
            calendar.set(Calendar.SECOND, 0);
            calendar.set(Calendar.MILLISECOND, 0);
            return calendar;
        }
        long millis = alarmMillis(reminder);
        if (millis > 0) calendar.setTimeInMillis(millis);
        return calendar;
    }

    private static long toMillis(String date, String time) {
        try {
            String value = time == null || time.isEmpty() ? date : date + " " + time;
            String pattern = time == null || time.isEmpty()
                    ? "yyyy-MM-dd" : "yyyy-MM-dd HH:mm";
            SimpleDateFormat parser = new SimpleDateFormat(pattern, Locale.US);
            parser.setLenient(false);
            Date parsed = parser.parse(value);
            return parsed == null ? -1L : parsed.getTime();
        } catch (Exception ignored) {
            return -1L;
        }
    }
}
