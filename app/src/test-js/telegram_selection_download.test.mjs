import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';

const script = readFileSync(
  new URL('../main/assets/telegram_selection_download.js', import.meta.url),
  'utf8'
);

class FakeElement {
  constructor() {
    this.children = [];
    this.listeners = {};
    this.style = {};
    this.textContent = '';
  }

  getClientRects() {
    return [1];
  }

  querySelector(selector) {
    return this.children.find((child) => `#${child.id}` === selector) || null;
  }

  addEventListener(type, listener) {
    this.listeners[type] = listener;
  }

  appendChild(child) {
    this.children.push(child);
  }
}

function createHarness({messages, downloadImpl, bridgeOverrides = {}, includeGlobals = true}) {
  const bar = new FakeElement();
  const calls = {batch: null, documents: [], files: new Map(), progress: [], finished: []};
  const expectedToken = '__PIXELPLAYER_BRIDGE_TOKEN__';
  const button = () => bar.children[0];
  const bridge = {
    beginBatch(token, batchId, total) {
      assert.equal(token, '__PIXELPLAYER_BRIDGE_TOKEN__');
      calls.batch = {batchId, total};
      return 'started';
    },
    beginFile(token, documentId, fileName, mimeType, size) {
      assert.equal(token, expectedToken);
      calls.documents.push({documentId, fileName, mimeType, size});
      return 'started';
    },
    progress(token, documentId, done, total) {
      assert.equal(token, expectedToken);
      calls.progress.push({documentId, done, total});
    },
    writeChunk(token, documentId, index, encoded) {
      assert.equal(token, expectedToken);
      const current = calls.files.get(documentId) || [];
      assert.equal(index, current.length);
      current.push(Buffer.from(encoded, 'base64'));
      calls.files.set(documentId, current);
      return true;
    },
    finishFile(token, documentId) {
      assert.equal(token, expectedToken);
      calls.finished.push(documentId);
      return true;
    },
    failFile(token, documentId, reason) {
      assert.equal(token, expectedToken);
      throw new Error(`unexpected failed file ${documentId}: ${reason}`);
    },
    finishBatch(token, batchId) {
      assert.equal(token, expectedToken);
      calls.finishedBatch = batchId;
    },
    ...bridgeOverrides
  };
  const window = {};
  if (includeGlobals) {
    window.appImManager = {chat: {selection: {getSelectedMessages: async () => messages}}};
    window.appDownloadManager = {downloadMedia: downloadImpl};
    window.PixelPlayerTelegramDownloads = bridge;
  }
  const document = {
    documentElement: {},
    querySelectorAll: (selector) => selector === '.selection-container' ? [bar] : [],
    createElement: () => new FakeElement()
  };
  class MutationObserver {
    constructor(callback) {
      this.callback = callback;
    }

    observe() {}
  }
  vm.runInNewContext(script, {
    window,
    document,
    MutationObserver,
    Blob,
    Uint8Array,
    btoa,
    console: {error() {}},
    setTimeout() {}
  });
  return {button, calls};
}

function message(document) {
  return {media: {document}};
}

function audioDocument(id, text, voice = false) {
  return {
    _: 'document',
    id,
    file_name: `song-${id}.mp3`,
    mime_type: 'audio/mpeg',
    size: text.length,
    attributes: [{_: 'documentAttributeAudio', title: `Song ${id}`, voice}]
  };
}

test('selection toolbar downloads unique songs using document media and forwards bytes', async () => {
  const payloads = new Map([
    ['41', 'first-song'],
    ['42', 'second-song']
  ]);
  const {button, calls} = createHarness({
    messages: [
      message(audioDocument(41, payloads.get('41'))),
      message(audioDocument(41, payloads.get('41'))),
      message(audioDocument(99, 'voice', true)),
      message(audioDocument(42, payloads.get('42')))
    ],
    downloadImpl: ({media}) => {
      assert.equal(media._, 'document');
      const blob = new Blob([payloads.get(String(media.id))]);
      blob.addNotifyListener = (callback) => callback({done: blob.size, total: blob.size});
      return blob;
    }
  });

  await button().listeners.click();

  assert.equal(calls.batch.total, 2);
  assert.deepEqual(calls.documents.map(({documentId}) => documentId), ['41', '42']);
  assert.deepEqual(calls.finished, ['41', '42']);
  assert.equal(calls.finishedBatch, calls.batch.batchId);
  assert.deepEqual(
    [...calls.files].map(([id, chunks]) => [id, Buffer.concat(chunks).toString()]),
    [['41', 'first-song'], ['42', 'second-song']]
  );
  assert.equal(calls.progress.length, 2);
  assert.match(button().textContent, /Saved 2, failed 0, skipped 0/);
});

test('missing Telegram internals are shown to the user rather than silently ignored', async () => {
  const {button, calls} = createHarness({
    messages: [],
    downloadImpl: null,
    includeGlobals: false
  });

  await button().listeners.click();

  assert.match(button().textContent, /Telegram download support is unavailable/);
  assert.equal(calls.batch, null);
});

test('notification permission failures are made explicit before starting downloads', async () => {
  const {button, calls} = createHarness({
    messages: [message(audioDocument(41, 'first-song'))],
    downloadImpl: () => {
      throw new Error('download should not start');
    },
    bridgeOverrides: {
      beginBatch(token, batchId, total) {
        assert.equal(token, '__PIXELPLAYER_BRIDGE_TOKEN__');
        calls.batch = {batchId, total};
        return 'notification_permission';
      }
    }
  });

  await button().listeners.click();

  assert.match(button().textContent, /Allow notifications for PixelPlayer/);
  assert.equal(calls.documents.length, 0);
  assert.equal(calls.finishedBatch, undefined);
});
