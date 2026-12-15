---
name: foojay-schedule-calendar
description: Show the publication calendar for foojay.io, one week per row with the number of scheduled posts per day and low-read (holiday) days flagged. Use before scheduling any post, and whenever asked for the calendar, free days, or a good day to publish.
---

# Publication calendar

From the repo root (after `git pull`, so merged posts are counted):

```
jbang --quiet .claude/skills/foojay-schedule-calendar/PostCalendar.java [weeks]
```

Tool output is not visible to the user: paste the table (and the legend lines) verbatim into your reply text, with no extra commentary unless asked. Never say "see above". It counts post bundles per day under
`content/posts`, which is what `/today/coming-soon/` lists, without the deploy
lag. Weeks run Monday to Sunday starting this week (default 4 weeks, more when
posts are scheduled further out); 🟦 marks the weekend columns.

## Low-read days (⚠️)

A day is flagged when public holidays fall on it in at least 3 of the main Java
markets (`COUNTRIES`, via Jollyday, which has no data for China), plus year-end
eves and bridge days (`YEAR_END`). When asked to schedule on a flagged day, say
so and propose the nearest unflagged day; schedule there only if the user
insists. Tune `COUNTRIES`, `MIN_COUNTRIES` and `YEAR_END` in the script.
