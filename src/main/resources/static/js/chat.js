// Exchange chat room: a small STOMP client over a WebSocket. Loaded only when a conversation is open.
(function () {
  const room = document.querySelector('.chat-room');
  if (!room) return;
  const convId = room.getAttribute('data-conv-id');
  const currentUserId = Number(room.getAttribute('data-user-id'));
  const pageSize = Number(room.getAttribute('data-page-size'));
  const messagesEl = document.getElementById('chatMessages');
  const form = document.getElementById('chatForm');
  const input = document.getElementById('chatInput');
  const sendBtn = document.getElementById('sendBtn');
  const statusEl = document.getElementById('wsStatus');
  const errorEl = document.getElementById('chatError');
  const earlierBtn = document.getElementById('loadEarlier');

  const INITIAL_RETRY_MS = 1000;
  const MAX_RETRY_MS = 30000;
  const ERROR_SUBSCRIPTION = 'sub-errors';
  const seenIds = new Set();
  // Texts sent but not yet echoed back by the server, so they can be returned to the input if they are lost.
  const unconfirmed = [];
  let ws = null;
  let buffer = '';
  let isLive = false;
  let hasConnected = false;
  let retryMs = INITIAL_RETRY_MS;
  let noticeTimer = null;

  messagesEl.querySelectorAll('.msg-row[data-id]').forEach(function (row) {
    seenIds.add(row.getAttribute('data-id'));
  });
  messagesEl.scrollTop = messagesEl.scrollHeight;

  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  const wsUrl = protocol + '//' + window.location.host + '/ws-chat';

  function frame(command, headers, body) {
    let out = command + '\n';
    for (const [k, v] of Object.entries(headers || {})) {
      out += k + ':' + v + '\n';
    }
    out += '\n' + (body || '') + '\0';
    return out;
  }

  function headerValue(headerPart, name) {
    const lines = headerPart.split('\n');
    for (const line of lines) {
      const i = line.indexOf(':');
      if (i > 0 && line.slice(0, i) === name) return line.slice(i + 1);
    }
    return '';
  }

  function showNotice(text) {
    statusEl.textContent = text;
    statusEl.classList.remove('online');
    clearTimeout(noticeTimer);
    noticeTimer = setTimeout(function () {
      if (isLive) {
        statusEl.textContent = 'Live';
        statusEl.classList.add('online');
      }
    }, 5000);
  }

  function showError(text) {
    errorEl.textContent = text;
    errorEl.hidden = false;
  }

  function forgetUnconfirmed(text) {
    const i = unconfirmed.indexOf(text);
    if (i >= 0) unconfirmed.splice(i, 1);
  }

  // Puts unsent text back without overwriting anything typed since.
  function restore(text) {
    if (!text) return;
    if (!input.value) {
      input.value = text;
    } else if (input.value !== text) {
      showError(errorEl.textContent + ' Not sent: "' + text + '"');
    }
  }

  function onSendError(error) {
    showError(error.message || 'Your message could not be sent. Try again.');
    // The server returns the text when it could read it; otherwise assume the latest one failed.
    const text = error.content != null ? error.content : unconfirmed[unconfirmed.length - 1];
    if (text != null) {
      forgetUnconfirmed(text);
      restore(text);
    }
  }

  // After a reconnect: whatever was pending before it and is still not in the history was probably lost.
  function restoreLost(pending) {
    const lost = pending.filter(function (text) { return unconfirmed.indexOf(text) >= 0; });
    if (lost.length === 0) return;
    lost.forEach(forgetUnconfirmed);
    showError('Your last message may not have been sent.');
    restore(lost[lost.length - 1]);
  }

  // Keeps rows sorted by message id, so live messages and fetched history land in the right order.
  function insertInOrder(row, id) {
    let before = null;
    if (id != null) {
      for (let i = messagesEl.children.length - 1; i >= 0; i--) {
        const existing = messagesEl.children[i];
        if (!(Number(existing.getAttribute('data-id')) > Number(id))) break;
        before = existing;
      }
    }
    messagesEl.insertBefore(row, before);
    if (before === null) messagesEl.scrollTop = messagesEl.scrollHeight;
  }

  // A link to the full-size photo, opened in a new tab. The address is this site's, and only a participant gets the bytes.
  function photoLink(url) {
    const link = document.createElement('a');
    link.className = 'msg-image-link';
    link.href = url;
    link.target = '_blank';
    link.rel = 'noopener';
    const img = document.createElement('img');
    img.className = 'msg-image';
    img.src = url;
    img.alt = 'Photo shared in this chat';
    img.loading = 'lazy';
    link.appendChild(img);
    return link;
  }

  function renderMessage(msg) {
    const key = msg.id != null ? String(msg.id) : null;
    if (key !== null) {
      if (seenIds.has(key)) return;
      seenIds.add(key);
    }
    const isMine = Number(msg.senderId) === currentUserId;
    if (isMine) forgetUnconfirmed(msg.content);
    const row = document.createElement('div');
    row.className = 'msg-row ' + (isMine ? 'mine' : 'theirs');
    if (key !== null) row.setAttribute('data-id', key);

    const bubble = document.createElement('div');
    bubble.className = 'msg-bubble';

    const meta = document.createElement('div');
    meta.className = 'msg-meta';
    const strong = document.createElement('strong');
    strong.textContent = isMine ? 'You' : (msg.senderName || 'Reader');
    const time = document.createElement('span');
    time.className = 'msg-time';
    // Formatted by the server in the application's zone, so live and stored messages read the same.
    time.textContent = msg.sentTime || '';
    meta.appendChild(strong);
    meta.appendChild(time);

    bubble.appendChild(meta);
    if (msg.imageUrl) bubble.appendChild(photoLink(msg.imageUrl));
    if (msg.content) {
      const p = document.createElement('p');
      p.textContent = msg.content;
      bubble.appendChild(p);
    }
    row.appendChild(bubble);
    insertInOrder(row, msg.id);
  }

  // One page of history, oldest first: the newest messages, or those older than the given id.
  function fetchHistory(beforeId) {
    let url = '/chat/' + encodeURIComponent(convId) + '/messages';
    if (beforeId != null) url += '?before=' + encodeURIComponent(beforeId);
    return fetch(url, { headers: { 'Accept': 'application/json' }, credentials: 'same-origin' })
      .then(function (res) {
        if (!res.ok) throw new Error('HTTP ' + res.status);
        return res.json();
      });
  }

  // Re-fetches after a reconnect, going further back until it meets a message shown before the reconnect.
  function resync(known, beforeId) {
    return fetchHistory(beforeId).then(function (list) {
      const overlaps = list.some(function (msg) { return known.has(String(msg.id)); });
      list.forEach(renderMessage);
      if (!overlaps && known.size > 0 && list.length === pageSize) return resync(known, list[0].id);
    });
  }

  if (earlierBtn) {
    earlierBtn.addEventListener('click', function () {
      const first = messagesEl.querySelector('.msg-row[data-id]');
      if (!first) return;
      earlierBtn.disabled = true;
      const fromBottom = messagesEl.scrollHeight - messagesEl.scrollTop;
      fetchHistory(first.getAttribute('data-id')).then(function (list) {
        list.forEach(renderMessage);
        messagesEl.scrollTop = messagesEl.scrollHeight - fromBottom;
        earlierBtn.disabled = false;
        if (list.length < pageSize) earlierBtn.hidden = true;
      }).catch(function () {
        earlierBtn.disabled = false;
        showNotice('Could not load earlier messages.');
      });
    });
  }

  function connect() {
    const socket = new WebSocket(wsUrl);
    buffer = '';
    ws = socket;
    socket.onopen = function () {
      socket.send(frame('CONNECT', { 'accept-version': '1.2', 'heart-beat': '0,0' }, ''));
    };
    socket.onmessage = function (event) {
      buffer += event.data;
      let idx;
      while ((idx = buffer.indexOf('\0')) !== -1) {
        const raw = buffer.slice(0, idx);
        buffer = buffer.slice(idx + 1);
        const trimmed = raw.replace(/^\n+/, '');
        if (!trimmed) continue;
        const splitIdx = trimmed.indexOf('\n\n');
        const headerPart = splitIdx >= 0 ? trimmed.slice(0, splitIdx) : trimmed;
        const bodyPart = splitIdx >= 0 ? trimmed.slice(splitIdx + 2) : '';
        const command = headerPart.split('\n')[0].trim();
        if (command === 'CONNECTED') {
          isLive = true;
          retryMs = INITIAL_RETRY_MS;
          statusEl.textContent = 'Live';
          statusEl.classList.add('online');
          sendBtn.disabled = false;
          // Taken before subscribing, so live messages arriving during the re-sync do not count.
          const known = new Set(seenIds);
          const pending = unconfirmed.slice();
          socket.send(frame('SUBSCRIBE', { id: ERROR_SUBSCRIPTION, destination: '/user/queue/errors' }, ''));
          socket.send(frame('SUBSCRIBE', { id: 'sub-0', destination: '/topic/chat/' + convId }, ''));
          if (hasConnected) {
            resync(known, null).then(function () { restoreLost(pending); }).catch(function () {
              showNotice('Could not refresh the earlier messages.');
            });
          }
          hasConnected = true;
        } else if (command === 'MESSAGE' && bodyPart) {
          try {
            const body = JSON.parse(bodyPart);
            if (headerValue(headerPart, 'subscription') === ERROR_SUBSCRIPTION) {
              onSendError(body);
            } else {
              renderMessage(body);
            }
          } catch (e) {
            console.error(e);
          }
        } else if (command === 'ERROR') {
          onSendError({ message: headerValue(headerPart, 'message') || 'The chat server rejected that request.' });
        }
      }
    };
    socket.onclose = function () {
      isLive = false;
      statusEl.textContent = 'Reconnecting...';
      statusEl.classList.remove('online');
      sendBtn.disabled = true;
      const delay = retryMs;
      retryMs = Math.min(retryMs * 2, MAX_RETRY_MS);
      setTimeout(connect, delay);
    };
  }

  form.addEventListener('submit', function (e) {
    e.preventDefault();
    const text = input.value.trim();
    if (!text || !isLive || !ws || ws.readyState !== WebSocket.OPEN) return;
    errorEl.hidden = true;
    errorEl.textContent = '';
    unconfirmed.push(text);
    ws.send(frame(
      'SEND',
      { destination: '/app/chat/' + convId, 'content-type': 'application/json' },
      JSON.stringify({ content: text })
    ));
    input.value = '';
  });

  // Photos. The reader picks a file, sees a preview, adds an optional caption and sends it. The server checks the bytes
  // again (magic bytes, size, dimensions); the checks here only save a round trip.
  const attachBtn = document.getElementById('attachBtn');
  const fileInput = document.getElementById('imageFile');
  const imageForm = document.getElementById('imageForm');
  const compose = document.getElementById('imageCompose');
  const preview = document.getElementById('imagePreview');
  const imageName = document.getElementById('imageName');
  const captionInput = document.getElementById('imageCaption');
  const imageSend = document.getElementById('imageSend');
  const imageClear = document.getElementById('imageClear');
  const imageHint = document.getElementById('imageHint');
  const maxImageBytes = Number(room.getAttribute('data-image-max-bytes')) || 3145728;
  const PHOTO_TYPES = ['image/jpeg', 'image/png', 'image/webp', 'image/gif'];
  let chosenFile = null;
  let uploading = false;
  let previewRun = 0;

  function megabytes(bytes) {
    return (bytes / 1048576).toFixed(bytes % 1048576 === 0 ? 0 : 1) + ' MB';
  }

  imageHint.textContent = 'JPEG, PNG, WebP or GIF, up to ' + megabytes(maxImageBytes);

  function clearPhoto() {
    chosenFile = null;
    previewRun++;
    fileInput.value = '';
    preview.removeAttribute('src');
    imageName.textContent = '';
    captionInput.value = '';
    compose.hidden = true;
  }

  function choosePhoto(file) {
    errorEl.hidden = true;
    errorEl.textContent = '';
    if (!file) return;
    if (file.type && PHOTO_TYPES.indexOf(file.type) < 0) {
      showError('Only JPEG, PNG, WebP or GIF photos can be shared.');
      fileInput.value = '';
      return;
    }
    if (file.size === 0) {
      showError('That file is empty. Choose another photo.');
      fileInput.value = '';
      return;
    }
    if (file.size > maxImageBytes) {
      showError('That photo is ' + megabytes(file.size) + '. The limit is ' + megabytes(maxImageBytes) + '.');
      fileInput.value = '';
      return;
    }
    const run = ++previewRun;
    const reader = new FileReader();
    reader.onload = function () {
      if (run !== previewRun) return;
      // A data: URL, which the page's img-src policy allows. The file name is shown as text only.
      preview.src = reader.result;
      imageName.textContent = file.name;
      chosenFile = file;
      compose.hidden = false;
    };
    reader.onerror = function () {
      showError('That photo could not be read. Choose another one.');
      fileInput.value = '';
    };
    reader.readAsDataURL(file);
  }

  // The server's reason when it gave one. A redirect means the session ended; a page instead of JSON means a
  // security or proxy refusal, which has no reason to show.
  function photoRefusal(res, data) {
    if (data && typeof data.message === 'string') return data.message;
    if (res.redirected) return 'Your session has ended. Sign in again to share photos.';
    if (res.status === 403) return 'The security check failed. Reload the page and try again.';
    return 'The photo could not be sent (HTTP ' + res.status + '). Try again.';
  }

  function setUploading(busy) {
    attachBtn.disabled = busy;
    imageClear.disabled = busy;
    imageSend.disabled = busy;
    imageSend.textContent = busy ? 'Sending...' : 'Send photo';
    imageForm.setAttribute('aria-busy', busy ? 'true' : 'false');
  }

  function sendPhoto(event) {
    event.preventDefault();
    if (uploading || !chosenFile) return;
    errorEl.hidden = true;
    errorEl.textContent = '';
    uploading = true;
    setUploading(true);
    const body = new FormData();
    const csrf = imageForm.querySelector('input[name="_csrf"]');
    if (csrf) body.append('_csrf', csrf.value);
    body.append('file', chosenFile, chosenFile.name);
    body.append('caption', captionInput.value.trim());
    fetch(imageForm.getAttribute('action'), {
      method: 'POST',
      body: body,
      credentials: 'same-origin',
      headers: { 'Accept': 'application/json' }
    }).then(function (res) {
      return res.json().catch(function () { return null; }).then(function (data) {
        if (res.ok && data && data.id != null) {
          renderMessage(data);
          clearPhoto();
          return;
        }
        throw new Error(photoRefusal(res, data));
      });
    }).catch(function (error) {
      showError(error.message || 'The photo could not be sent. Try again.');
    }).then(function () {
      uploading = false;
      setUploading(false);
    });
  }

  attachBtn.addEventListener('click', function () { fileInput.click(); });
  fileInput.addEventListener('change', function () { choosePhoto(fileInput.files[0] || null); });
  imageClear.addEventListener('click', clearPhoto);
  imageForm.addEventListener('submit', sendPhoto);

  connect();
})();
