# Calendar recurrence limits

Calendar v1 expands recurring events within the requested date range. It uses biweekly 0.6.8 to read iCalendar data.

## Period-valued RDATE

HomeHQ uses each period's start and duration. A synthetic UTC feed with an explicit end on January 3 and a duration on January 4 produced the expected three-hour and two-hour occurrences.

## RANGE=THISANDFUTURE

Calendar v1 does not apply a range override to later occurrences. It applies the override only to the occurrence identified by `RECURRENCE-ID`.

In the synthetic daily series, the January 2 override moved the event from 09:00–10:00 UTC to 11:00–13:00 UTC. January 3 and 4 still appeared at 09:00–10:00 UTC. A feed that requires the range change can therefore show incorrect later dates or times. The provider can supply individual overrides for each affected occurrence to avoid this limit.
