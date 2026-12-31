export interface DisplayScheduleValue {
  delay: number;
  unit: 'seconds' | 'minutes';
  ambient: string;
  night: string;
}

export function validDisplaySchedule(schedule: DisplayScheduleValue) {
  return (schedule.unit === 'seconds' || schedule.unit === 'minutes')
    && Number.isInteger(schedule.delay) && schedule.delay >= 1
    && schedule.delay <= (schedule.unit === 'seconds' ? 7200 : 120)
    && /^([01]\d|2[0-3]):[0-5]\d$/.test(schedule.ambient)
    && /^([01]\d|2[0-3]):[0-5]\d$/.test(schedule.night)
    && schedule.ambient !== schedule.night;
}

export function screensaverDelaySeconds(schedule: DisplayScheduleValue) {
  return schedule.delay * (schedule.unit === 'minutes' ? 60 : 1);
}

function minutes(value: string) {
  const [hour, minute] = value.split(':').map(Number);
  return hour * 60 + minute;
}

export function scheduledDisplayMode(schedule: DisplayScheduleValue, now: Date): 'ambient' | 'night' {
  const begin = minutes(schedule.ambient), end = minutes(schedule.night);
  const current = now.getHours() * 60 + now.getMinutes();
  const inAmbient = begin < end ? current >= begin && current < end : current >= begin || current < end;
  return inAmbient ? 'ambient' : 'night';
}

export function nextAmbientStartFor(schedule: DisplayScheduleValue, now: Date) {
  const start = new Date(now);
  const [hour, minute] = schedule.ambient.split(':').map(Number);
  start.setHours(hour, minute, 0, 0);
  if (start <= now) start.setDate(start.getDate() + 1);
  return start;
}
