///usr/bin/env jbang "$0" "$@" ; exit $?
//DEPS de.focus-shift:jollyday-core:2.25.0
//DEPS de.focus-shift:jollyday-jackson:2.25.0
//DEPS org.slf4j:slf4j-nop:2.0.16
//JAVA 21

import de.focus_shift.jollyday.core.Holiday;
import de.focus_shift.jollyday.core.HolidayManager;
import de.focus_shift.jollyday.core.ManagerParameters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Markdown calendar of posts per day from this week on, run from the repo root:
 * {@code jbang .claude/skills/foojay-schedule-posts-single/PostCalendar.java [weeks]}.
 * Counts bundles under content/posts/YYYY/MM/DD, the source of /today/coming-soon/.
 */
public class PostCalendar {

    // Main Java-audience markets; a day is low-read when MIN_COUNTRIES have it off.
    static final List<String> COUNTRIES = List.of("US", "CA", "GB", "DE", "FR", "NL", "BE", "ES", "IT",
            "PL", "IN", "CN", "JP", "KR", "BR", "AU", "SG", "CH", "SE", "IL");
    static final int MIN_COUNTRIES = 3;

    // Eves and bridge days no country lists as a holiday: month * 100 + day.
    static final Set<Integer> YEAR_END = Set.of(1224, 1231, 102);

    public static void main(String[] args) throws IOException {
        int weeksMin = args.length > 0 ? Integer.parseInt(args[0]) : 4;
        LocalDate today = LocalDate.now();

        Map<LocalDate, Integer> counts = new TreeMap<>();
        try (Stream<Path> days = Files.walk(Path.of("content/posts"), 4)) {
            days.filter(p -> p.getNameCount() == 6 && Files.isDirectory(p)).forEach(p -> {
                try {
                    var date = LocalDate.of(Integer.parseInt(p.getName(2).toString()),
                            Integer.parseInt(p.getName(3).toString()), Integer.parseInt(p.getName(4).toString()));
                    counts.merge(date, 1, Integer::sum);
                } catch (RuntimeException ignored) {
                    // not a dated bundle
                }
            });
        }

        LocalDate start = today.with(DayOfWeek.MONDAY);
        LocalDate last = counts.keySet().stream().filter(d -> !d.isBefore(today)).max(LocalDate::compareTo).orElse(today);
        LocalDate end = last.isAfter(start.plusWeeks(weeksMin).minusDays(1)) ? last : start.plusWeeks(weeksMin).minusDays(1);
        end = end.with(DayOfWeek.SUNDAY);

        Map<LocalDate, List<String>> off = new TreeMap<>();
        List<String> unsupported = new ArrayList<>();
        for (String country : COUNTRIES) {
            try {
                HolidayManager manager = HolidayManager.getInstance(ManagerParameters.create(country));
                for (Holiday h : manager.getHolidays(start, end)) {
                    off.computeIfAbsent(h.getDate(), k -> new ArrayList<>()).add(country);
                }
            } catch (IllegalStateException e) {
                unsupported.add(country);
            }
        }

        System.out.println("| Week | Mon | Tue | Wed | Thu | Fri | 🟦 Sat | 🟦 Sun |");
        System.out.println("|---|---|---|---|---|---|---|---|");
        List<String> flagged = new ArrayList<>();
        for (LocalDate week = start; !week.isAfter(end); week = week.plusWeeks(1)) {
            StringBuilder row = new StringBuilder("| " + week.getMonth().toString().substring(0, 1)
                    + week.getMonth().toString().substring(1, 3).toLowerCase() + " " + "%02d".formatted(week.getDayOfMonth()) + " |");
            for (int i = 0; i < 7; i++) {
                LocalDate d = week.plusDays(i);
                int n = counts.getOrDefault(d, 0);
                String value = d.isBefore(today) ? "·" : String.valueOf(n);
                boolean isToday = d.equals(today);
                boolean low = isLow(d, off);
                if (low && !d.isBefore(today)) {
                    List<String> c = off.get(d);
                    flagged.add(c == null || c.size() < MIN_COUNTRIES
                            ? "%s (eve/bridge)".formatted(label(d))
                            : "%s (%d countries)".formatted(label(d), c.size()));
                }
                row.append(' ').append(isToday ? "**" + d.getDayOfMonth() + "**" : d.getDayOfMonth())
                        .append(": ").append(value).append(low ? " ⚠️" : "").append(isToday ? " ◀" : "").append(" |");
            }
            System.out.println(row);
        }
        System.out.println("\n⚠️ " + String.join("; ", flagged));
        if (!unsupported.isEmpty()) {
            System.out.println("\nNo Jollyday data for: " + String.join(" ", unsupported));
        }
        System.out.println("\n🟦 weekend · ◀ today · ⚠️ low-read day · · past");
    }

    static boolean isLow(LocalDate d, Map<LocalDate, List<String>> off) {
        return off.getOrDefault(d, List.of()).size() >= MIN_COUNTRIES
                || YEAR_END.contains(d.getMonthValue() * 100 + d.getDayOfMonth());
    }

    static String label(LocalDate d) {
        return "%s %02d".formatted(d.getMonth().toString().charAt(0) + d.getMonth().toString().substring(1, 3).toLowerCase(), d.getDayOfMonth());
    }
}
