import '../css/tokens.css';
import '../css/base.css';
import '../css/views/tasks.css';
import '../css/views/shopping.css';
import '../css/views/photos.css';
import '../css/views/ambient.css';
import '../css/views/components.css';
import './icons';
import './data';
import './app';
import './slideshow';
import './views/tasks';
import './views/shopping';
import { installPhotosView } from './views/photos';
import { startPhotoClient } from './photo-client';
import { installScreensavers } from './views/ambient';
import { startCalendarClient } from './calendar-client';
import { startWeatherClient } from './weather-client';
import { installCalendarView } from './views/calendar';
import { installSettingsView } from './views/settings';
import { installNoticeboard } from './views/noticeboard';
import { installWeatherDetailsBridge } from './weather-ui';
import type { Dashboard } from './calendar-types';

document.addEventListener('DOMContentLoaded', () => {
  const app: Dashboard = window.App;
  const stage = app.$('#stage');
  if (!stage) return;
  stage.dataset.calendarV1 = '';
  let weatherDetailsClose: (() => void) | null = null;
  window.addEventListener('homehq-open-weather-details', () => {
    weatherDetailsClose?.();
    weatherDetailsClose = app.openWeatherDetailsDialog?.() || null;
  });
  window.addEventListener('homehq-close-weather-details', () => {
    weatherDetailsClose?.();
    weatherDetailsClose = null;
  });
  installWeatherDetailsBridge(app);
  startCalendarClient(app);
  startWeatherClient(app);
  startPhotoClient(app);
  installPhotosView(app);
  installCalendarView(app);
  installNoticeboard(app);
  installSettingsView(app);
  installScreensavers(app);
  app.start();
});
