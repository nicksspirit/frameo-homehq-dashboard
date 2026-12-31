import { render } from 'preact';
import { useState } from 'preact/hooks';
import { Button, FloatingDialog, Icon, PageHeader, SegmentedControl, ToastBanner } from '../js/components/primitives';
import { frameApi } from '../js/frame-api';
import { deletePhoto } from '../js/photo-client';

function PrimitiveChecks() {
  const [view, setView] = useState<'today' | 'calendar'>('today');
  const [dialogOpen, setDialogOpen] = useState(false);
  const [requestState, setRequestState] = useState('Not requested');
  const [photoActionError, setPhotoActionError] = useState('Not requested');

  async function checkFrameRequest() {
    const result = await frameApi<{ status: string }>('/api/weather');
    setRequestState(result.ok ? result.value?.status ?? 'empty-response' : result.error.kind);
  }

  return <div>
    <PageHeader kicker="HomeHQ" title="Primitive checks" subtitle="Browser behaviour and accessible controls" />
    <Button variant="primary" onClick={() => setDialogOpen(true)}>Open details</Button>
    <SegmentedControl<'today' | 'calendar'>
      label="Choose page"
      value={view}
      options={[{ value: 'today', label: 'Today', count: 2 }, { value: 'calendar', label: 'Calendar' }]}
      onChange={setView}
    />
    <p data-testid="selected-view">{view}</p>
    <Button aria-label="Run frame request" onClick={() => void checkFrameRequest()}><Icon name="check" />Run frame request</Button>
    <div data-testid="button-variants">
      {(['default', 'primary', 'danger', 'ghost', 'link'] as const).map(variant => <Button variant={variant}>{variant}</Button>)}
    </div>
    <p data-testid="request-state">{requestState}</p>
    <Button onClick={() => void deletePhoto('missing-photo').then(result => {
      setPhotoActionError(result.ok ? 'deleted' : result.error.message);
    })}>Delete missing photo</Button>
    <p data-testid="photo-action-error">{photoActionError}</p>
    <ToastBanner message="Saved" />
    <FloatingDialog open={dialogOpen} title="Details" onClose={() => setDialogOpen(false)} size="small">
      <p>Dialog content</p>
      <Button variant="danger" onClick={() => setDialogOpen(false)}>Close details</Button>
    </FloatingDialog>
  </div>;
}

const root = document.querySelector<HTMLElement>('#primitive-tests');
if (!root) throw new Error('Primitive test root is missing.');
render(<PrimitiveChecks />, root);
