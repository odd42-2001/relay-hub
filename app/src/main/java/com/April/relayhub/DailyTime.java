package com.April.relayhub;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Calendar-day boundaries. All statistics code accepts an immutable, injectable clock snapshot. */
public final class DailyTime {
    private DailyTime() {}
    public interface Clock { long now(); TimeZone zone(); }
    public static final Clock DEVICE = new Clock() {
        public long now() { return System.currentTimeMillis(); }
        public TimeZone zone() { return TimeZone.getDefault(); }
    };
    public static final String SITE = "SITE_UNDECLARED";
    public static Window capture() { return capture(DEVICE); }
    public static Window capture(Clock clock) { return at(clock.now(), clock.zone()); }

    public static final class Window {
        public final long now, start, end;
        public final String date, zoneId;
        private final TimeZone zone;
        private Window(long now, TimeZone z) {
            this.now = now;
            zone = (TimeZone) z.clone();
            zoneId = zone.getID();
            date = format(now, zone);
            Calendar c = Calendar.getInstance(zone, Locale.US);
            c.setTimeInMillis(now);
            c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0);
            c.set(Calendar.SECOND, 0);
            c.set(Calendar.MILLISECOND, 0);
            start = c.getTimeInMillis();
            c.add(Calendar.DATE, 1); // deliberately not start + 86400000 (DST)
            end = c.getTimeInMillis();
        }
        public boolean sameDay(Window other) {
            return other != null && zoneId.equals(other.zoneId) && date.equals(other.date);
        }
        public boolean contains(long ms) { return ms >= start && ms < end && ms <= now; }
        public String offsetDate(int days) {
            Calendar c = Calendar.getInstance(zone, Locale.US);
            c.setTimeInMillis(start);
            c.add(Calendar.DATE, days);
            return format(c.getTimeInMillis(), zone);
        }
        public List<String> sevenDates() {
            List<String> out = new ArrayList<>();
            for (int i = -6; i <= 0; i++) out.add(offsetDate(i));
            return out;
        }
        public Window inZone(String id) {
            if (zoneId.equals(id)) return this;
            TimeZone z = knownZone(id);
            return z == null ? this : at(now, z);
        }
        public boolean sameBounds(String basis) {
            if (zoneId.equals(basis)) return true;
            TimeZone z = knownZone(basis);
            if (z == null) return false;
            Window w = at(now, z);
            return date.equals(w.date) && start == w.start && end == w.end;
        }
    }
    public static Window at(long now, TimeZone zone) {
        if (zone == null) throw new IllegalArgumentException("zone required");
        return new Window(now, zone);
    }
    public static String format(long ms, TimeZone zone) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(zone);
        return f.format(new Date(ms));
    }
    public static boolean validDate(String date) {
        if (date == null || !date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return false;
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        f.setLenient(false);
        ParsePosition p = new ParsePosition(0);
        Date parsed = f.parse(date, p);
        return parsed != null && p.getIndex() == date.length();
    }
    public static TimeZone knownZone(String id) {
        if (id == null || id.isEmpty() || SITE.equals(id)) return null;
        if ("Z".equals(id) || "UTC".equalsIgnoreCase(id)) return TimeZone.getTimeZone("UTC");
        for (String candidate : TimeZone.getAvailableIDs())
            if (candidate.equals(id)) return TimeZone.getTimeZone(id);
        if (id.matches("GMT[+-](?:0[0-9]|1[0-4]):[0-5][0-9]")) return TimeZone.getTimeZone(id);
        return null; // TimeZone.getTimeZone silently maps invalid IDs to GMT: never use that fallback.
    }
    /** Reject invalid/fractional/overflowing epochs. Contemporary Unix seconds or milliseconds. */
    public static long epochMillis(Object value) {
        if (value == null) return -1;
        try {
            double d = Double.parseDouble(value.toString());
            if (!Double.isFinite(d) || d <= 0 || d != Math.rint(d)) return -1;
            if (d < 100000000000d) d *= 1000d;
            if (d > Long.MAX_VALUE) return -1;
            return (long) d;
        } catch (Exception ignored) { return -1; }
    }
    public static String basisLabel(String zone) {
        return SITE.equals(zone) || zone == null || zone.isEmpty() ? "站点日·时区未声明" : zone;
    }
}
