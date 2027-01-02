import { retryScripture, scriptureState } from '../scripture';
import styles from './scripture.module.css';

export function ScriptureView() {
  const { status, selection, stale } = scriptureState.value;
  const verse = selection?.passage;
  return <article class={styles.scripture}>
    <div class={styles.label}>Weekly memory verse{verse ? ' · ' + verse.translation : ''}</div>
    <h1>Scripture</h1>
    {verse && <>
      <blockquote>{verse.text}</blockquote>
      <p class={styles.reference}>{verse.reference} · {verse.translation}</p>
    </>}
    {stale && <p role="status">Last known verse. The current verse is unavailable.</p>}
    {!verse && status === 'loading' && <p role="status">Loading weekly Scripture…</p>}
    {status === 'empty' && <p role="status">No weekly Scripture is available.</p>}
    {status === 'error' && <p role="status">Weekly Scripture could not be loaded. <button type="button" onClick={retryScripture}>Retry</button></p>}
  </article>;
}
