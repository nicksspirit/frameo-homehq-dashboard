export interface DisplayScheduleValue {
  delay: number;
  unit: 'seconds' | 'minutes';
  ambient: string;
  night: string;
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
