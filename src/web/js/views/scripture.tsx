import { dashboardClock } from '../dashboard-clock';
import { weeklyScripture } from '../scripture';
import styles from './scripture.module.css';

export function ScriptureView() {
  const verse = weeklyScripture(dashboardClock.value);
  return <article class={styles.scripture}>
    <div class={styles.label}>Weekly memory verse · NIV</div>
    <h1>Scripture</h1>
    <blockquote>{verse.text}</blockquote>
    <p class={styles.reference}>{verse.reference}</p>
  </article>;
}
