export {};

declare global {
  // The existing dashboard views share these globals. New components use the typed dashboard interface.
  var App: any;
  var DATA: any;
  interface Window {
    App: typeof App;
    DATA: typeof DATA;
    ICONS: Record<string, string>;
    homeHQCalendarSession?: string;
  }
}
