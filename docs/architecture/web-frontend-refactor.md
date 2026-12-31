# HomeHQ Web Frontend Refactor Specification

## Problem Statement

The HomeHQ web dashboard for Papa and Georgette's Frameo photo frame is caught mid-migration between two incompatible architectures: an imperative ES5-style global shell (`window.App`, `window.DATA`, raw `innerHTML` string rendering, and manual DOM patching) and a partially introduced Preact + `@preact/signals` layer.

From the owners' perspective, parts of the current dashboard still reflect an outdated demo rather than their actual needs: the To-do experience is modeled around family "chores" with person ownership, star rewards, and time-of-day routine tabs; the Shopping view hardcodes stores and usuals with no way to manage them; and overlapping modal mechanisms allow inconsistent behavior (such as opening two Weather Details dialogs on Today or leaving modals open across screensaver transitions).

From a maintenance perspective, pure business logic is tangled with DOM manipulation, timers, and implicit globals; TypeScript `strict` mode is disabled with `any` throughout; four separate API clients duplicate session handling and origin checks; three competing event systems (`@preact/signals`, `App.on`/`App.emit`, and `window.dispatchEvent`) obscure data flow; and global CSS prefixes (`p-nb-*`, `p-cal-*`, `s-*`, `ch-*`) invite style collisions. Because of this coupling, verifying UI logic requires running a full Vite production build and headless Chromium suite rather than fast, isolated tests.

## Solution

Consolidate the entire HomeHQ web frontend into a single strict-TypeScript Preact and `@preact/signals` application built around a **functional core, imperative shell** architecture.

The user experience will be unified under a clear 4-layer viewport model—**`PageView`** (full-screen routes on the left rail), **`FloatingView`** (at most one active modal over the current page), **`Screensaver`** (`Ambient` and `Night` idle displays), and **`Toast`** (non-blocking feedback with optional Undo)—backed by 6 orthogonal, strictly typed state machines and a small library of shared UI components.

At the same time, replace the outdated demo features with the owner-requested experience from the product notes: a single general **Todo** checklist tied to calendar days and persisted in SQLite (with month-end completed-queue expiry, overdue carry-over, and hard delete), a **Shopping** view with manageable Stores and Usuals, a **Photo Upload** QR flow, and a calm **Today** noticeboard. Styling will move to **CSS Modules with Lightning CSS** while preserving the Frameo Android WebView 106 / Chrome 61 color compatibility constraint.

## User Stories

### Shell, Navigation, and Display Modes
1. As a frame owner, I want a persistent vertical navigation rail on the left with **Today**, **Calendar**, **Todo**, **Shopping**, **Photos**, the **Clock**, and **Settings** (below the clock), so that every main destination is one tap away.
2. As a frame owner, I want switching between `PageView` destinations to feel immediate and automatically dismiss any open `FloatingView`, so that modals never linger on top of the wrong screen.
3. As a frame owner, I want only one `FloatingView` open at a time (dismissible via Close, Escape, or tapping the backdrop), so that dialogs never stack or duplicate.
4. As a frame owner, I want the dashboard to return to **Today** after 60 seconds of inactivity on another page, so that the frame stays anchored on the daily overview.
5. As a frame owner, I want the frame to enter the scheduled **Ambient** photo display or **Night** dim clock after my configured screensaver delay (default 2 minutes), dismissing any open `FloatingView` first, so that the frame rests cleanly when unattended.
6. As a frame owner, I want to double-tap the Today or rail clock to start the scheduled **Ambient** or **Night** Screensaver immediately.
7. As a frame owner, I want to tap anywhere on the **Ambient** display to return to **Today** in day mode, so that waking the frame is effortless.
8. As a frame owner, I want to tap the **Night** display to open **Night Dashboard** mode and return to the scheduled Screensaver after 20 seconds of inactivity, so that I can check the board at night without blinding the room.
9. As a frame owner, I want to long-press (800ms) the rail clock to toggle between **Day** and **Night Dashboard** modes, so that I can manually dim or brighten the dashboard anytime.
10. As a frame owner, I want the screensaver to automatically switch between **Ambient** and **Night** when the local clock crosses my scheduled daytime/nighttime boundaries, so that the frame adapts throughout the day without interaction.
11. As a frame owner, I want to leave HomeHQ and return to the Frameo launcher or Android settings from **Settings**, so that the app is never a permanent lock-in kiosk.

### Today (Noticeboard)
12. As a frame owner, I want a calm Noticeboard layout with the clock, next event, and weather on the left and stacked **To-do** and **Shopping** previews on the right, so that I can scan the day at a glance.
13. As a frame owner, I want the Next Event area to show only the next upcoming timed event for today (title, time range, and optional location as plain informational text), so that I know what is coming up next without clutter.
14. As a frame owner, I want long event titles on Today to scroll gently and offer a **Full title** `FloatingView` when truncated, so that I can read long titles without breaking the layout.
15. As a frame owner, I want the Next Event area to display today's date in large, bold type whenever no later timed event remains today, so that the panel never looks broken or empty.
16. As a frame owner, I want the Today weather panel to show current conditions, compact location, and the next 4 hourly forecasts (or a clear unavailable state with **Why unavailable?**), and open **Weather Details** on tap, so that I can check the forecast and troubleshoot issues quickly.
17. As a frame owner, I want a clock-warning notice whenever the Frameo's Android clock or timezone needs attention, so that time-sensitive views stay accurate.
18. As a frame owner, I want Today to show a preview of the single general **Todo** list (without people or lanes) and a taller **Shopping** preview with item count, with quick links to open each full `PageView`, so that I can read more items without navigating away.

### Todo
19. As a frame owner, I want one general Todo checklist associated with a selected calendar day—always displaying the day and date—with no family member lanes, owners, stars, or Morning/After School/Evening tabs, so that managing household tasks is simple.
20. As a frame owner, I want to add a task to the displayed calendar day, complete an active task, and view tasks persisted in SQLite via the Frameo backend, so that tasks survive reloads and restarts.
21. As a frame owner, I want completing a task to move it out of the active checklist into a **Completed** queue (not delete it) until the end of the month in which it was created, so that I can verify what was done recently without cluttering the active list.
22. As a frame owner, I want incomplete tasks to carry forward across months and be clearly marked as **Overdue**, so that unfinished items are never silently lost.
23. As a frame owner, I want to manually hard-delete either an active task or a completed task, so that I can remove mistakes or unneeded entries permanently.

### Calendar
24. As a frame owner, I want to view my read-only public iCloud calendar in **Today**, **3 Day**, **Week**, and **Month** views with Previous, **Go to today**, and Next navigation, so that I can check upcoming plans at any zoom level.
25. As a frame owner, I want all-day events shown in a distinct strip above the timed grid, timed events positioned accurately with source colors, and a live current-time line across today's column, so that the schedule is easy to read.
26. As a frame owner, I want overlapping timed events laid out in side-by-side lanes (or grouped into a `+N more` button that opens the `CalendarOverlap` `FloatingView` when columns are narrow), so that no event is hidden.
27. As a frame owner, I want tapping an event (or picking one from the overlap list) to open the `CalendarEvent` `FloatingView` with full title, time, multi-day range, location, and notes, so that I can read details without leaving the calendar.
28. As a frame owner, I want tapping a day in Month view to open that day in Today view, so that I can inspect busy days quickly.
29. As a frame owner, I want the calendar to refresh automatically in the background (including during screensavers) and support a manual **Refresh** button and **Calendar source** link, applying each complete refresh atomically across all views.

### Shopping
30. As a frame owner, I want a categorized shopping list with an **All** filter and one filter per store (each showing its active item count), so that I can view everything or filter by the store I am visiting.
31. As a frame owner, I want to check off items with a brief cancellable delay and an Undo toast, adjust quantities (`-`/`+`), and open a **Got it** drawer to revive or clear checked items, so that accidental taps are easy to recover from.
32. As a frame owner, I want a **Manage Stores** `FloatingView` to add, rename, or remove stores without silently deleting existing shopping items assigned to those stores, so that I can tailor the list to the stores I actually visit.
33. As a frame owner, I want a **Usuals** panel where tapping a usual adds it to the active shopping list (and clearly shows if it is already on the list with its quantity), without editing the usual itself, so that restocking staples takes one tap.
34. As a frame owner, I want a separate **Manage Usuals** `FloatingView` to add, edit, or remove reusable usual items (with name, category, and optional preferred store), so that my suggestions stay tailored to my household.

### Photos & Screensavers
35. As a frame owner, I want a fullscreen photo slideshow supporting **Auto**, **Cover**, **Pair**, **Collage**, and **Polaroid** layouts, previous/next navigation, caption toggling, and favourite toggling, using only owner-provided photos.
36. As a frame owner, I want favourite photos to appear more frequently and "On this day" photos to be prioritized in both the Photos slideshow and the Ambient screensaver, so that meaningful memories surface naturally.
37. As a frame owner, I want a **Gallery** `FloatingView` (opened from the upper-left Gallery button) showing library usage (`N of 50 photos · M of 10 favourites`), a thumbnail grid, and a detail pane for favouriting (enforcing the 10-favourite limit) and 2-step deletion (permanently removing the photo from Gallery and slideshows).
38. As a frame owner, I want an **Upload photo** `FloatingView` (accessible from Photos and Gallery) showing a QR code and local Wi-Fi URL for mobile upload, and clearly indicating when the 50-photo limit is reached, so that I can add new photos from my phone.
39. As a frame owner, I want the **Ambient** and **Night** screensavers to apply a subtle 60-second pixel shift, show available weather (omitting weather cleanly when unavailable), show clock warnings, and display the next upcoming event (today's next event on Ambient; next morning's event on Night).

### Settings & Weather Details
40. As a frame owner, I want **Settings** to let me adjust Frameo brightness with an auto-saving slider and a **Use system brightness** button independently of saving the display schedule, so that brightness reacts immediately.
41. As a frame owner, I want to configure and persist screensaver delay (seconds or minutes) and daytime/nighttime start times in local time, with clear validation feedback.
42. As a frame owner, I want to switch between **Fahrenheit (°F)** and **Celsius (°C)** with immediate UI feedback and automatic rollback if the frame fails to save the change.
43. As a frame owner, I want a **Weather Details** `FloatingView` showing current conditions, 12-hour forecast, location/update facts, clock warning, **Try again** refresh, **Update location** (automatic Frame Location detection or manual Open-Meteo Geocoding place search), and expandable technical diagnostics.
44. As a frame owner, I want a **Manage Frameo** panel in Settings for changing the calendar source, opening Android Wi-Fi settings, opening Android settings, reloading HomeHQ, and returning to the frame launcher.

## Implementation Decisions

### 1. Functional Core, Imperative Shell & Strict TypeScript
- Enable `"strict": true` in `tsconfig.json`. Eliminate `window.App`, `window.DATA`, `window.ICONS`, and all `any` types across the web codebase.
- Separate every domain into two layers:
  - **Pure functional core**: Pure transition functions, selectors, formatters, and validators taking explicit inputs (including `now: Date`, never calling `new Date()` or reading global signals internally). No DOM, no `fetch`, no `localStorage`, no `setInterval`.
  - **Imperative shell**: Thin Preact components, signal stores, timers, `fetch` adapters, and event listeners that feed events into the pure core and execute resulting side effects.
- Replace exception-based control flow across API clients with a lightweight zero-dependency `Result<T, E>` discriminated union (`{ ok: true; value: T } | { ok: false; error: E }`) and explicit domain error unions.

### 2. Four-Layer Viewport Model (`PageView` vs. `FloatingView`)
- Replace the legacy DOM router (`app.register`, `prebuild`, `refreshStale`, `#sheetLayer`, and multiple ad-hoc `<dialog>` elements) with a single Preact root mounted once at boot.
- Keep `PageView` and `FloatingView` strictly separated:
  - **Layer 1 — `PageView`**: Always exactly one active route selected via the rail.
  - **Layer 2 — `FloatingView`**: At most one active modal rendered by a single `<FloatingViewHost />` over the current `PageView` without unmounting it.
  - **Layer 3 — `Screensaver`**: Full-screen `Ambient` or `Night` overlay when `displayMode` is `'ambient' | 'night'`.
  - **Layer 4 — `Toast`**: Single non-blocking feedback banner with optional Undo action.

```ts
export type PageView = 'home' | 'calendar' | 'tasks' | 'shopping' | 'photos' | 'settings';

export type FloatingView =
  | { kind: 'none' }
  | { kind: 'weather-details' }
  | { kind: 'photo-gallery' }
  | { kind: 'photo-upload' }
  | { kind: 'calendar-event'; eventId: string }
  | { kind: 'calendar-overlap'; eventIds: string[] }
  | { kind: 'full-event-title'; title: string }
  | { kind: 'manage-stores' }
  | { kind: 'manage-usuals' };

export type DisplayMode = 'day' | 'ambient' | 'night' | 'nightdash';

export interface ShellState {
  displayMode: DisplayMode;
  pageView: PageView;
  floatingView: FloatingView;
  idleSeconds: number;
}
```

- **Shell transition invariants**:
  - Switching `PageView` resets `floatingView` to `{ kind: 'none' }`.
  - Idle 60s in `day` mode resets `floatingView` to `{ kind: 'none' }` and sets `pageView` to `'home'`.
  - Entering `ambient` or `night` resets `floatingView` to `{ kind: 'none' }` and sets `pageView` to `'home'`.
  - Selecting an event inside `calendar-overlap` atomically transitions `floatingView` to `{ kind: 'calendar-event', eventId }`.
  - Eliminates the `homehq-open-weather-details` window event bridge and its duplicate-modal bug.

### 3. Six Orthogonal State Machines
1. **Shell & Display Machine**: Owns `ShellState` above, driven by pure transitions (`selectPage`, `openFloatingView`, `closeFloatingView`, `tickIdle`, `resetIdle`, `toggleNightDash`, `wakeFromScreensaver`, `applyScheduleBoundary`).
2. **Host Session Machine**: Consolidates the 4 duplicated origin checks (`http://127.0.0.1:8765`), `window.homeHQCalendarSession` reads, and `homehq-calendar-ready` listeners into one shared client and signal:
   ```ts
   export type HostSession =
     | { kind: 'browser-dev' }
     | { kind: 'waiting-for-session' }
     | { kind: 'connected'; token: string };
   ```
   All server-backed clients call a single shared `frameApi` helper injecting `X-Home-HQ-Session` and `cache: 'no-store'`.
3. **Server-Backed Domain Stores**:
   - **Calendar Store**: `CalendarSyncState` (`browser-dev | unconfigured | loading | ready | unavailable`) with single serialized range/revision fetch queue and source-epoch guard, plus `CalendarViewState` (`mode: 'day' | '3day' | 'week' | 'month'`, `focusDate: Date | null`).
   - **Weather Store**: Replace the nullable `WeatherState` bag with a discriminated union:
     ```ts
     export type WeatherFailureReason =
       | 'location-permission'
       | 'location-not-found'
       | 'network'
       | 'weather-service';

     export type WeatherStatusState =
       | { kind: 'loading' }
       | { kind: 'available'; current: WeatherCurrent; hourly: WeatherHour[] }
       | { kind: 'unavailable'; reason: WeatherFailureReason; diagnostics: string };

     export interface WeatherSnapshot {
       status: WeatherStatusState;
       location: WeatherLocation | null;
       lastSuccess: number | null;
       temperatureUnit: TemperatureUnit;
       clock: ClockStatus;
     }
     ```
     Normalize backend failure categories (`location_permission` → `location-permission`, `no_internet` → `network`, etc.) once at the API boundary. Preserve optimistic `°F` ↔ `°C` conversion with rollback on failure.
   - **Photos Store**: `PhotoLibraryState` (`loading | ready { photos, syncing } | unavailable { error }`) with immutable record updates (no `Object.assign` in-place mutation), 750ms loading retry / 3000ms error retry, 50-photo and 10-favourite limit helpers, and upload info state for `photo-upload`.
   - **Todo Store (SQLite-backed)**: General checklist keyed by calendar day (`selectedDate`), no people/owners/stars/routines. Each task carries `id`, `title`, `createdDate`, and lifecycle state (`active` vs. `completed { completedAt }`). Pure core functions compute:
     - `isOverdue(task, today)` for incomplete tasks carried forward across periods/months.
     - `isVisibleInCompletedQueue(task, today)` keeping completed tasks until the end of the month of `createdDate`.
     - Hard-delete removes a task permanently from either active or completed state.
   - **Shopping Store**: Categorized items, dynamic `stores` list, and dynamic `usuals` list (with `name`, `category`, and optional `preferredStoreId`), plus UI filters (`selectedStore: 'all' | string`, `searchQuery`, `checkedDrawerOpen`) and cancellable 1200ms `Checking` state per item. Removing or renaming a store updates store filters/labels without silently deleting shopping items (re-homing orphaned items cleanly to "No store" / unassigned).
4. **Slideshow Deck Machine**: Pure state `{ layout, showCaptions, current, queue, history, slideCount }` with pure transitions (`advanceSlide`, `previousSlide`, `changeLayout`, `toggleCaptions`, `syncLibrary`) taking an explicit RNG/shuffle function and `now: Date`. Shared by both the **Photos** `PageView` and **Ambient** `Screensaver`.
5. **Device Controls & Display Settings**:
   - `displaySchedule` pure functions (`validSchedule`, `screensaverDelaySeconds`, `scheduledMode(schedule, now)`, `nextAmbientStart(schedule, now)`) taking `schedule` explicitly instead of reading a signal.
   - `BrightnessState`: `loading | ready { applied, display, applying, error? } | load-failed { error }` with a serialized latest-wins save queue independent of the Display Schedule form (`0` = system brightness).
   - `DeviceActionState`: `idle | running { action } | failed { message }`.
   - Local `PlaceSearchState` inside Weather Details: `idle | searching | results { places } | saving { placeId } | failed { message }`.
6. **Toast Machine**: `Hidden | Visible { message, icon?, tone?, durationMs, onUndo? }` rendered by one `<ToastBanner />`.

### 4. Reusable Component Library
Extract and reuse these components across `PageView`s, `FloatingView`s, and `Screensaver`s so changes happen in one place:
- **Shell & Framing**: `<FloatingDialog />` (powers all 8 `FloatingView`s with unified native `<dialog>`, backdrop dismiss, Escape handling, focus management, and size variants), `<PageHeader />` (kicker, serif `<h1>`, subtitle, right-hand control slot), `<ToastBanner />`.
- **Core UI Primitives**: Typed `<Icon name size />` (replacing `window.ICONS` and `dangerouslySetInnerHTML`), `<SegmentedControl />` (Calendar modes, Shopping store filters with counts, Photos layouts, Settings `°F`/`°C`), `<Button />` (`default | primary | danger | ghost | link` with 44px touch targets), `<StatusMessage />`, `<EmptyState />`.
- **Shared Domain Components & Hooks**: `<SlideshowStage />` (shared by Photos and Ambient), `<WeatherIcon />`, `<ClockWarning />`, `usePixelShift()`, and `useLongPress()`.
- Do **not** build `<Avatar />` (people/ownership is removed) and keep one-off layouts (`TimedGrid`, `MonthGrid`, `BrightnessSlider`, `PlaceSearch`) local to their feature modules.

### 5. Styling Architecture: CSS Modules with Lightning CSS
- Configure Vite to use Lightning CSS (`css.transformer: 'lightningcss'`) and `build.cssMinify: 'lightningcss'`.
- Keep global design tokens (`tokens.css`, including `[data-mode]` day/night/ambient variables) and base shell layout (`base.css`) global; convert every `PageView`, `FloatingView`, and `Screensaver` stylesheet to `*.module.css`.
- **Critical Frameo WebView 106 constraint**: Explicitly pin `css.lightningcss.targets: { chrome: 61 << 16 }` alongside `build.cssTarget: 'chrome61'` so Lightning CSS never rewrites `rgba()` or `transparent` into 4/8-digit hex colors (`#0000`, `#ffffffbf`), which the Frameo's WebView rejects.
- Use `css.lightningcss.cssModules.pattern` (not PostCSS's `generateScopedName`, which Lightning CSS ignores): readable `'[name]_[local]_[hash]'` in development, `'[hash]'` in production.

```ts
export default defineConfig(({ mode }) => ({
  css: {
    transformer: 'lightningcss',
    lightningcss: {
      targets: { chrome: 61 << 16 },
      cssModules: {
        pattern: mode === 'production' ? '[hash]' : '[name]_[local]_[hash]',
      },
    },
  },
  build: {
    target: 'chrome106',
    cssTarget: 'chrome61',
    cssMinify: 'lightningcss',
  },
  server: { host: true },
}));
```

### 6. Phased Migration Strategy
Execute in vertical slices so the app builds and passes tests at every milestone:
1. **Foundation**: Enable `strict: true`, configure Lightning CSS Modules (verifying zero 4/8-digit hex output), build `Result<T, E>`, `HostSession`, shared `frameApi`, and core UI primitives (`Icon`, `Button`, `SegmentedControl`, `FloatingDialog`, `PageHeader`, `ToastBanner`).
2. **Shell & Display Lifecycle**: Replace `app.ts` global shell with the Preact root, `ShellState` (`PageView` / `FloatingView` / `Screensaver` / `Toast`), Rail, and pure `display-settings` transitions.
3. **Weather & Settings**: Refactor Weather to the strict `WeatherSnapshot` union, move `WeatherDetails` into `<FloatingViewHost />`, migrate Settings + `Brightness` queue, and update browser tests to semantic/`data-testid` selectors.
4. **Calendar & Photos**: Refactor Calendar to `CalendarSyncState` + `FloatingView` dialogs; extract pure `SlideshowDeck` + `<SlideshowStage />` shared by Photos and Ambient; add `PhotoGallery` and `PhotoUpload` `FloatingView`s.
5. **Todo & Shopping (New Customer Spec)**: Replace legacy `tasks.ts` and `shopping.ts` (and delete `window.DATA`) with the SQLite-backed general **Todo** `PageView` and upgraded **Shopping** `PageView` + `ManageStores` and `ManageUsuals` `FloatingView`s.

## Testing Decisions

### What Makes a Good Test
- Test **external observable behavior** (rendered text, ARIA states, API requests, persisted state, and pure state transitions), never internal component structure or CSS class names.
- Because production builds mangle CSS Module class names to `[hash]`, browser tests must query elements via ARIA roles/labels, accessible text, or explicit `data-testid` attributes—never class selectors like `.brightness-field` or `.weather-hour`.

### Agreed Testing Seams (Minimal Surface: 2 Seams)
1. **Primary Seam — End-to-End Browser & HTTP Fixture Seam (Existing Prior Art)**:
   - Prior art: `tests/run-browser-tests.py` and `tests/weather-ui.test.mjs`, which compile the production Vite bundle, run a mock `127.0.0.1:8765` HTTP fixture server, and drive headless Chromium.
   - Use this seam to verify full user flows across `PageView`s, `FloatingView`s, `Screensaver`s, API contract headers (`X-Home-HQ-Session`), brightness auto-save vs. display schedule independence, optimistic `°F`/`°C` conversion and rollback, weather unavailable/retry/location-search flows, single-modal exclusivity, and built-CSS Chrome 61 hex-color compliance.
   - Replace direct `window.App.go(...)` / `window.App.setMode(...)` test calls with real rail clicks, clock gestures, or a minimal explicit test hook only for time/idle advancement.
2. **Secondary Seam — Pure Functional Core Unit Test Seam (New, Fast)**:
   - Run `node --test` directly against pure TypeScript core modules with zero DOM and zero Vite build.
   - Cover:
     - **Shell & Display transitions**: 60s return to Today, configurable Screensaver delay, return to the scheduled Screensaver after 20s in Night Dashboard, scheduled transitions between Ambient and Night, and automatic FloatingView dismissal on tab change or idle.
     - **Todo lifecycle**: Month-end completed-queue expiry, cross-month overdue carry-over, and hard deletion.
     - **Shopping logic**: Store rename/removal without losing items, usuals add/quantity detection, category matching, and cancellable check-off transitions.
     - **Weather & Calendar core**: Failure category normalization, `°F` ↔ `°C` conversion, overlap lane grouping, and date range calculations.
     - **Slideshow deck**: Favourite weighting, On-this-day prioritization, layout auto-selection, and prev/next history.

## Out of Scope

- **Chores, family members, and gamification**: No `people` roster, task ownership/assignment, `<Avatar />`, star points, weekly hit/miss grids, `WhoDidChore` modal, or Morning/After School/Evening routine pills.
- **Agents view**: Completely removed from navigation and codebase.
- **Smart-home / IoT controls and family presence**: No home device controls, house status cards, or member location/ETA panels.
- **Calendar authoring**: HomeHQ is strictly a read-only calendar viewing surface; no creating, editing, or deleting calendar events.
- **Today travel/action clutter**: No "Leave now" pill, departure countdown, or clickable links on Today's Next Event title/location.
- **Demo or stock imagery**: No Picsum, stock photos, or synthetic family history captions in Photos or Ambient.
- **Permanent kiosk lockdown**: Owners must remain able to exit HomeHQ to the Frameo launcher and Android settings.
- **Backend transport or framework rewrites**: Keep the Java `127.0.0.1:8765` single-origin HTTP server architecture and keep Preact + Vite as the frontend stack.

## Further Notes

- **Open design details from `TEMP_SPEC.md` (to confirm during ticket slicing)**:
  - Final display format for timestamped uploaded photo titles.
  - Exact default night-time hours and any additional Frameo hardware controls exposed beyond brightness.
  - Exact iCloud public-link event fields available in the owner's live feed and final Calendar overlap visual styling.
- **Java backend coordination**: The SQLite-backed Todo endpoints (and Shopping store/usual persistence endpoints, if persisted server-side alongside Todo) should follow the existing `/api/<domain>` + `X-Home-HQ-Session` contract so the shared `frameApi` client handles them uniformly.
- **Build verification guard**: Add a quick post-build check (or test assertion) confirming the minified CSS bundle contains no 4-digit or 8-digit hex color tokens (`#[0-9a-fA-F]{4}\b` or `#[0-9a-fA-F]{8}\b`) to guard the Frameo WebView 106 constraint permanently.
- **Workflow handoff**: This document is the durable decision record for the refactor; slice it into disposable, single-session implementation tickets when ready to execute.

## Approved Clarifications

- The implementation tickets under `Plan the Preact frontend refactor` own this refactor. Product behavior decisions stay in their existing feature tickets. New To-do and Shopping backend operations are separate Java prerequisites.
- Foundation enables `strict: true` and adds accurate temporary types to retained legacy modules. It adds no new `any`. Complete removal of legacy globals and every `any` is required before final verification.
- The Shell slice establishes one permanent Preact root. Temporary adapters may host retained views when exactly one writer owns each host subtree. Later slices replace every adapter.
- Inactive PageViews remain mounted and hidden. Their local timers, observers, animations, and slideshow work stop. Resume without resetting retained local state. Only approved domain synchronization continues in the background; avoid polling or layout measurement for hidden views.
- Photos and Ambient share pure deck logic and `SlideshowStage`, but own independent deck state. Ambient uses Auto and selects an allowed layout independently at random for each photo. A layout that needs more photos uses the existing safe fallback.
- `Result<T, E>` represents expected request and validation failures. Programming defects may throw. Browser development fixtures are explicit and never appear as live Frameo data. Inject the clock and idle scheduler; no production global test hook is needed.
- Configure CSS Modules and Lightning CSS in Foundation. Convert the styles owned by each later vertical slice. Preserve `chrome61` color compatibility and check the production CSS for 4/8-digit hex colors.
- Java and frontend work proceed in parallel. The captured HTTP contract is the integration boundary. Final verification follows both lineages. Photo Upload starts after both lineages, as its map specifies.
