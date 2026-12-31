# Android to Web Navigation Interface

## Purpose

HomeHQ's Android shell can request navigation inside the bundled dashboard. The interface is independent of the legacy dashboard implementation and does not expose a compatibility `window.App` object.

## Web Interface

The dashboard installs `window.homeHQNavigation` after the current page shell and its destinations are ready.

```ts
type NativePage = 'home' | 'calendar' | 'tasks' | 'shopping' | 'photos' | 'settings';

type NativeNavigationResult =
  | { readonly ok: true }
  | { readonly ok: false; readonly error: 'page-not-ready' };

interface HomeHQNavigation {
  navigate(page: NativePage): NativeNavigationResult;
}
```

`navigate` is synchronous. It returns success after the page shell accepts the destination. It returns `page-not-ready` when the interface or requested destination is unavailable. The Android shell may show its native controls when a navigation request returns `page-not-ready`. It must not retry by calling a legacy global.

## Lifecycle

- The web shell installs the interface after its destination registry is available.
- The web shell removes the interface when its owner is disposed, if the global still refers to that installation.
- Android checks the result before relying on navigation. A missing interface has the same meaning as `page-not-ready`.
- Android return from system Settings and Wi-Fi requests `home` after the bundled page is ready. A page reload may delay that request until the next page-finished notification.
- Android session token injection and `homehq-calendar-ready` remain separate from navigation.
- `homehq-calendar-source-changed` remains the existing Calendar notification.

## Ownership

The Android activity owns native menus, external Settings and Wi-Fi launches, and return-to-Home requests. The web shell owns destination validity and page navigation. The interface has no authority to launch Android activities or to change the host session.

## Verification

Browser checks call the typed interface and verify its result and destination. Frameo checks verify navigation, dashboard reload, and return to Today after Android Settings and Wi-Fi.
