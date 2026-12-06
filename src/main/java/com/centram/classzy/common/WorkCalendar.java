package com.centram.classzy.common;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.jdbc.core.JdbcTemplate;

/** A school's working week: which weekdays work, and, when Saturday works, which Saturdays of the month (1st to 5th). */
public final class WorkCalendar {
    private WorkCalendar() {}

    public static final String ALL_SATURDAYS = "1,2,3,4,5";

    /** Which Saturday of the month a date falls in (1 for days 1–7, and so on). */
    public static int weekOfMonth(LocalDate d) { return (d.getDayOfMonth() - 1) / 7 + 1; }

    public static Set<Integer> parseWeeks(String csv) {
        Set<Integer> out = new TreeSet<>();
        if (csv != null) for (String p : csv.split(",")) {
            try { int n = Integer.parseInt(p.trim()); if (n >= 1 && n <= 5) out.add(n); } catch (NumberFormatException ignored) { /* skip */ }
        }
        return out;
    }

    public static String toCsv(Set<Integer> weeks) {
        Set<Integer> clean = new TreeSet<>();
        if (weeks != null) for (Integer w : weeks) if (w != null && w >= 1 && w <= 5) clean.add(w);
        return clean.isEmpty() ? ALL_SATURDAYS : String.join(",", clean.stream().map(String::valueOf).toList());
    }

    public record Week(Set<DayOfWeek> days, Set<Integer> saturdays) {
        /** True when school runs on this date (ignoring holidays). */
        public boolean works(LocalDate d) {
            if (!days.contains(d.getDayOfWeek())) return false;
            return d.getDayOfWeek() != DayOfWeek.SATURDAY || saturdays.contains(weekOfMonth(d));
        }
    }

    /** Reads the school's working week; with nothing configured it is Monday to Friday. */
    public static Week load(JdbcTemplate jdbc, long institutionId) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String d : jdbc.queryForList("select day_of_week from institution_working_days where institution_id = ?", String.class, institutionId)) {
            try { days.add(DayOfWeek.valueOf(d.trim().toUpperCase(Locale.ROOT))); } catch (IllegalArgumentException ignored) { /* unknown name */ }
        }
        if (days.isEmpty()) days.addAll(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY));
        List<String> w = jdbc.queryForList("select saturday_weeks from institutions where id = ?", String.class, institutionId);
        Set<Integer> sats = parseWeeks(w.isEmpty() ? ALL_SATURDAYS : w.get(0));
        if (sats.isEmpty()) sats = parseWeeks(ALL_SATURDAYS);
        return new Week(days, new LinkedHashSet<>(sats));
    }
}
