# HomeHQ

HomeHQ gives a household a shared Frameo display for time, weather, calendar events, photos, tasks, and shopping.

## Language

**Weather Snapshot**:
The current conditions and short forecast supplied for a location and shown across HomeHQ's weather displays.
_Avoid_: Live weather, weather data

**Weather Details**:
The owner-facing explanation of a **Weather Snapshot**'s availability, location, and update status.
_Avoid_: Weather error, diagnostics

**Frame Location**:
The physical place associated with the Frameo for its **Weather Snapshot**.
_Avoid_: Home location, current location

**Clock Status**:
The owner-facing state of the Frameo's Android time and timezone, including whether the displayed clock needs attention.
_Avoid_: Clock error, time health

**Temperature Unit**:
The device-level preference for displaying temperatures in Fahrenheit or Celsius.
_Avoid_: Units, weather units

**PageView**:
One primary HomeHQ destination available from the navigation rail.
_Avoid_: Route, screen

**FloatingView**:
A focused interaction shown above the current **PageView**.
_Avoid_: Modal, sheet, popup

**Screensaver**:
The Ambient or Night display shown while HomeHQ is idle.
_Avoid_: Screensaver mode, sleep page

**Shopping list item**:
An active quantity that can be assigned to a Store. Checking it off deletes its active database row. Its catalog entry stays available for Undo and future adds.
