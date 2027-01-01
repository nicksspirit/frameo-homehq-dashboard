const picker = document.getElementById('photo-picker');
const add = document.getElementById('add');
const queueElement = document.getElementById('queue');
const send = document.getElementById('send');
const message = document.getElementById('message');
const time = document.getElementById('time');
const review = document.getElementById('review');
const confirmation = document.getElementById('confirmation');
const progressArea = document.getElementById('progress-area');
const progress = document.getElementById('progress');
const progressText = document.getElementById('progress-text');
const sessionMessage = document.getElementById('session-message');
const token = new URLSearchParams(location.search).get('token');
const maximumPhotos = 10;
const maximumBytes = 20 * 1024 * 1024;
let queue = [];
let batchId = null;
let expiresAt = 0;
let sessionActive = false;
let sessionEnded = false;
let checkingSession = false;
let uploading = false;
let invalidIndex = -1;

document.getElementById('address').textContent = location.host;

function fileProblem(file) {
  const extension = /\.(jpe?g|png)$/i.test(file.name);
  const supportedType = !file.type || file.type === 'image/jpeg' || file.type === 'image/png';
  if (!extension || !supportedType) return 'Choose a JPEG or PNG photo. HEIC files are not supported.';
  if (!file.size || file.size > maximumBytes) return 'Choose a photo smaller than or equal to 20 MiB.';
  return '';
}

function fileSize(bytes) {
  return bytes >= 1024 * 1024 ? `${(bytes / (1024 * 1024)).toFixed(1)} MiB` : `${Math.max(1, Math.ceil(bytes / 1024))} KiB`;
}

function newBatchId() {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
}

function updateControls() {
  send.disabled = !sessionActive || uploading || !queue.length || queue.some(item => item.problem);
  picker.disabled = !sessionActive || uploading;
  add.disabled = !sessionActive || uploading || queue.length >= maximumPhotos;
  queueElement.querySelectorAll('button').forEach(button => { button.disabled = uploading; });
}

function renderQueue() {
  queueElement.replaceChildren();
  document.getElementById('selected-count').textContent = `${queue.length} selected`;
  add.hidden = !queue.length;
  document.querySelector('.picker').hidden = Boolean(queue.length);
  queue.forEach((item, index) => {
    const row = document.createElement('li');
    row.className = `queue-item${item.problem || index === invalidIndex ? ' invalid' : ''}`;
    const image = document.createElement('img');
    image.alt = '';
    if (!item.problem) image.src = item.preview;
    const details = document.createElement('div');
    const name = document.createElement('p');
    name.className = 'file-name';
    name.textContent = item.file.name;
    const size = document.createElement('p');
    size.className = 'file-size';
    size.textContent = fileSize(item.file.size);
    details.append(name, size);
    if (item.problem || index === invalidIndex) {
      const error = document.createElement('p');
      error.className = 'file-problem';
      error.textContent = item.problem || 'The frame could not accept this photo.';
      details.append(error);
    }
    const remove = document.createElement('button');
    remove.type = 'button';
    remove.textContent = 'Remove';
    remove.setAttribute('aria-label', `Remove ${item.file.name}`);
    remove.addEventListener('click', () => {
      URL.revokeObjectURL(item.preview);
      queue.splice(index, 1);
      queueChanged();
    });
    row.append(image, details, remove);
    queueElement.append(row);
  });
  updateControls();
}

function queueChanged() {
  batchId = null;
  invalidIndex = -1;
  message.textContent = '';
  renderQueue();
}

picker.addEventListener('change', () => {
  const files = Array.from(picker.files || []);
  picker.value = '';
  if (!files.length) return;
  if (queue.length + files.length > maximumPhotos) {
    message.textContent = 'Choose up to 10 photos per upload. Remove photos or choose fewer files.';
    return;
  }
  files.forEach(file => {
    const problem = fileProblem(file);
    queue.push({ file, problem, preview: problem ? '' : URL.createObjectURL(file) });
  });
  queueChanged();
  if (queue.some(item => item.problem)) message.textContent = 'Remove the marked files before sending.';
});

add.addEventListener('click', () => picker.click());

function updateTime() {
  const seconds = Math.max(0, Math.ceil((expiresAt - performance.now()) / 1000));
  if (!seconds) {
    sessionActive = false;
    time.textContent = 'Upload session ended';
    sessionMessage.hidden = false;
  } else {
    const minutes = Math.floor(seconds / 60);
    time.textContent = `${minutes}:${String(seconds % 60).padStart(2, '0')} remaining`;
  }
  updateControls();
}

function endSession() {
  sessionEnded = true;
  expiresAt = 0;
  updateTime();
}

async function checkSession() {
  if (sessionEnded || checkingSession) return;
  if (!token) {
    endSession();
    return;
  }
  checkingSession = true;
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 5000);
  try {
    const response = await fetch(`/upload/status?token=${encodeURIComponent(token)}`, {
      cache: 'no-store', signal: controller.signal,
    });
    if ([401, 403, 410].includes(response.status)) {
      endSession();
      return;
    }
    if (!response.ok) throw new Error('Session unavailable');
    const status = await response.json();
    if (!Number.isFinite(status.remainingSeconds) || status.remainingSeconds <= 0) {
      endSession();
      return;
    }
    if (sessionEnded) return;
    expiresAt = performance.now() + status.remainingSeconds * 1000;
    sessionActive = true;
    sessionMessage.hidden = true;
    updateTime();
  } catch {
    if (sessionEnded) return;
    if (!sessionActive) time.textContent = 'Cannot connect to the frame. Retrying…';
    sessionMessage.hidden = false;
  } finally {
    clearTimeout(timeout);
    checkingSession = false;
  }
}

function sendBatch() {
  if (send.disabled) return;
  if (!batchId) batchId = newBatchId();
  const form = new FormData();
  queue.forEach(item => form.append('photos', item.file, item.file.name));
  const request = new XMLHttpRequest();
  request.open('POST', `/upload/batch?token=${encodeURIComponent(token)}`);
  request.timeout = 180000;
  request.setRequestHeader('X-HomeHQ-Batch-Id', batchId);
  uploading = true;
  invalidIndex = -1;
  message.textContent = '';
  progressArea.hidden = false;
  progress.value = 0;
  progressText.textContent = 'Sending photos…';
  updateControls();
  request.upload.addEventListener('progress', event => {
    if (!event.lengthComputable) return;
    const percent = Math.round(event.loaded / event.total * 100);
    progress.value = percent;
    progressText.textContent = percent === 100 ? 'Waiting for the frame to save…' : `${percent}% sent`;
  });
  request.addEventListener('loadend', () => {
    uploading = false;
    progressArea.hidden = true;
    let result = {};
    try { result = JSON.parse(request.responseText); } catch { }
    if (request.status >= 200 && request.status < 300 && Array.isArray(result.savedNames)
        && result.savedNames.length === queue.length && result.savedNames.every(name => typeof name === 'string')) {
      const names = document.getElementById('saved-names');
      names.replaceChildren();
      result.savedNames.forEach(name => {
        const row = document.createElement('li');
        row.textContent = String(name);
        names.append(row);
      });
      review.hidden = true;
      const title = document.getElementById('saved-title');
      const count = result.savedNames.length;
      title.textContent = count === 1 ? '1 photo received' : `${count} photos received`;
      confirmation.hidden = false;
      title.focus();
      queue.forEach(item => URL.revokeObjectURL(item.preview));
      queue = [];
      batchId = null;
      return;
    }
    if ([401, 403, 410].includes(request.status)) endSession();
    if (Number.isInteger(result.fileIndex) && result.fileIndex >= 0 && result.fileIndex < queue.length) {
      invalidIndex = result.fileIndex;
    }
    message.textContent = typeof result.error === 'string' ? result.error
      : 'The frame did not confirm the upload. Retry the same queue to avoid duplicate photos.';
    renderQueue();
  });
  request.send(form);
}

send.addEventListener('click', sendBatch);
document.getElementById('another').addEventListener('click', () => {
  confirmation.hidden = true;
  review.hidden = false;
  queueChanged();
  picker.focus();
});

void checkSession();
setInterval(() => {
  if (expiresAt) updateTime();
}, 1000);
setInterval(() => { void checkSession(); }, 15000);
