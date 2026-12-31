import '../css/tokens.css';
import '../css/base.css';
import '../css/views/components.css';
import { createDashboard, startDashboard } from './app';
import { startPhotoClient } from './photo-client';
import { startCalendarClient } from './calendar-client';
import { startWeatherClient } from './weather-client';
import { installNativeNavigation } from './native-navigation';

document.addEventListener('DOMContentLoaded', () => {
  const app = createDashboard();
  startCalendarClient(app);
  startWeatherClient(app);
  startPhotoClient(app);
  installNativeNavigation(app);
  startDashboard(app);
});
