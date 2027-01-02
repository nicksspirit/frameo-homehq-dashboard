# Consolidate the web frontend in a typed Preact shell

Status: Accepted

## Context

The HomeHQ dashboard is between two architectures. The legacy architecture uses `window.App`, `window.DATA`, raw `innerHTML` rendering, manual DOM updates, global events, mutable demo state, and shared CSS prefixes. A partial Preact and `@preact/signals` layer also exists.

This split causes these problems:

- Business logic is coupled to DOM work, timers, and global state.
- TypeScript strict mode is disabled and `any` hides contract errors.
- Several API clients duplicate session and origin handling.
- Competing event systems obscure data flow.
- Styles can collide across features.
- UI logic needs a full production build to test.

The Frameo runs Android WebView 106. Its CSS handling must stay compatible with Chrome 61 output and must not receive 4-digit or 8-digit hexadecimal colors.

## Decision

Replace the legacy frontend with one strict-TypeScript Preact and `@preact/signals` application. Use Functional Core, Imperative Shell.

- Pure cores own explicit state transitions, selectors, formatters, and validators.
- Pure cores receive explicit inputs, including time and timezone data.
- Pure cores must not use the DOM, `fetch`, storage, timers, or global signal values.
- Signals, Preact components, timers, event listeners, and HTTP adapters form the imperative shell.
- Use `Result<T, E>` for expected request and validation failures. Programming defects remain exceptions.

### Application shell

- Mount one Preact root at boot.
- Remove `window.App`, `window.DATA`, `window.ICONS`, the legacy DOM router, and duplicate global event paths.
- Expose `window.homeHQNavigation` only after the destination registry is ready. Its `navigate(page)` method accepts `home | calendar | tasks | shopping | photos | settings` and returns `{ ok: true }` or `{ ok: false, error: 'page-not-ready' }`. A missing interface has the same failure meaning. Android may show native controls after this failure and must not call a legacy global.
- Android requests `settings` when HomeHQ Settings opens Android settings, Wi-Fi, the date and time settings, or the frame launcher. The native fallback controls request `home`. Android keeps the request pending across a WebView reload and sends it after the bundled page is ready.
- Keep Android session token injection and Calendar notifications separate from navigation.
- Keep one active PageView.
- Keep at most one FloatingView over the active page.
- Keep an optional full-screen Screensaver.
- Keep at most one Toast.
- Use one FloatingView host and one native dialog. Close, Escape, backdrop action, page navigation, and Screensaver entry must dismiss the FloatingView and restore focus.
- Keep inactive PageViews mounted and hidden. Retain their local state. Pause their local timers, observers, animations, layout work, and slideshow work. Continue only approved domain synchronization.
- Return to Today after 60 seconds of idle time in day mode.
- Enter Ambient or Night after the configured screensaver delay. The default delay is 2 minutes.
- Return from Night Dashboard to the scheduled Screensaver after 20 seconds of idle time.
- Use Ambient during the configured daytime hours and Night during the configured nighttime hours. Apply the schedule on entry and while the Screensaver is active.
- Offer Show photos on the Night screensaver. Keep Ambient active for the saved Night photo duration, which defaults to 30 minutes and accepts 1–120 minutes. At the end of the duration, apply the current schedule. Waking Ambient cancels the temporary duration and returns to Today.
- Preserve immediate touch navigation, keyboard activation, URL hashes, the long-press clock control, double-tap Screensaver entry, and the exit path to the Frameo launcher or Android settings.

### State boundaries

Use these orthogonal state machines:

1. Shell and display state for PageView, FloatingView, Screensaver, Toast, idle, and display mode.
2. Host Session state for the loopback session.
3. Server-backed domain stores for Calendar, Weather, Photos, Todo, and Shopping.
4. Slideshow Deck state for Photos and Ambient.
5. Device Controls state for brightness, display schedule, and device actions.
6. Toast state for one non-blocking message with an optional Undo action.

The Host Session and shared `frameApi` boundary own these values and behaviors:

- Origin `http://127.0.0.1:8765`.
- `window.homeHQCalendarSession`.
- `homehq-calendar-ready` and native `homehq-calendar-source-changed` notifications.
- The `X-Home-HQ-Session` request header.
- `cache: 'no-store'`.
- Existing HTTP paths, parameters, polling, and error behavior.

Development fixtures must be explicit and must never appear as live Frameo data. Inject the clock, idle scheduler, and random source where behavior needs them.

### Components and styles

- Build shared `Icon`, `Button`, `SegmentedControl`, `FloatingDialog`, `PageHeader`, and `Toast` primitives.
- Use accessible names, keyboard operation, focus handling, and 44-pixel touch targets.
- Keep design tokens and base shell styles global.
- Use CSS Modules for PageView, FloatingView, and Screensaver styles.
- Use CSS Module names `[name]_[local]_[hash]` in development and `[hash]` in production.
- Configure Lightning CSS transformation and minification.
- Set JavaScript output to Chrome 106.
- Set CSS output to Chrome 61.
- Read browser tests through roles, labels, accessible text, or explicit test IDs. Do not select mangled CSS Module class names.
- Reject 4-digit and 8-digit hexadecimal colors in production CSS.

### Migration

- Enable `strict` TypeScript mode.
- Add accurate temporary types to retained legacy modules. Do not add new `any`.
- Build the typed foundation first: `Result<T, E>`, Host Session, `frameApi`, CSS Module configuration, core test runner, and shared primitives.
- Replace the global shell with the Preact shell and viewport layers.
- Migrate Weather, Settings, Calendar, Photos, Ambient, and Night in vertical slices.
- Temporary adapters may host retained views only when one writer owns each subtree. Remove every adapter before final verification.
- Replace legacy Todo and Shopping views with typed stores once their backend operations and product rules exist.
- Remove every legacy global, legacy rendering path, and `any` before final verification.

### Preserved product and provider contracts

- Keep the existing loopback HTTP origin, session security, API paths, and response contracts unchanged during the existing-feature refactor.
- Keep Open-Meteo as the forecast and geocoding provider.
- Keep Calendar read-only.
- Keep a path from HomeHQ to the Frameo launcher and Android settings.
- Use only owner-provided photos. Do not show demo images or synthetic family-history captions.
- Do not add family-member ownership, chores, gamification, smart-home controls, or calendar authoring to this refactor.

## Verification

Use two test seams:

1. Run browser end-to-end tests against a mock loopback HTTP server and the production Vite bundle. Cover PageView and FloatingView behavior, Screensaver transitions, session headers, brightness independence, Temperature Unit rollback, weather recovery, location search, modal exclusivity, accessibility, and Chrome 61 CSS compatibility.
2. Run pure TypeScript core tests with `node --test` and no DOM or Vite build. Cover shell transitions, idle and schedule rules, Todo lifecycle, Shopping rules, weather and calendar logic, and slideshow behavior.

Run `poe check`, `poe build`, the core tests, the browser tests, `poe test`, and applicable Frameo checks. Final acceptance requires strict mode, no legacy globals, no `any`, and passing production CSS checks.

## Consequences

- Domain behavior becomes testable without a browser.
- One session and HTTP boundary replaces duplicated clients.
- One viewport owner prevents duplicate modal and event paths.
- Feature styles no longer rely on global prefixes.
- The migration needs temporary adapters and careful ordering to keep the app usable.
- Development is slower until the foundation and shell are complete.
