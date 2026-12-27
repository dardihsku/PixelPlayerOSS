(function () {
    if (window.__pixelPlayerTelegramBatchDownloadInstalled) return;
    window.__pixelPlayerTelegramBatchDownloadInstalled = true;
    const bridgeToken = '__PIXELPLAYER_BRIDGE_TOKEN__';

    function installButton() {
        const bars = Array.from(document.querySelectorAll('.selection-container'));
        const bar = bars.find((node) => node.getClientRects().length > 0);
        if (!bar || bar.querySelector('#pixelplayer-download-selected')) return;

        const button = document.createElement('button');
        button.id = 'pixelplayer-download-selected';
        button.type = 'button';
        button.className = 'btn-primary btn-transparent text-bold';
        button.title = 'Download selected songs';
        button.textContent = '↓ Download';
        button.style.cssText = 'margin-inline-start:8px;white-space:nowrap;cursor:pointer;';
        button.addEventListener('click', async function () {
            const originalLabel = button.textContent;
            button.disabled = true;
            let bridge = null;
            let batchId = '';
            let batchStarted = false;
            let saved = 0;
            let failed = 0;
            let skipped = 0;
            try {
                const selection = window.appImManager && window.appImManager.chat &&
                    window.appImManager.chat.selection;
                const manager = window.appDownloadManager;
                bridge = window.PixelPlayerTelegramDownloads;
                if (!selection || typeof selection.getSelectedMessages !== 'function' ||
                    !manager || typeof manager.downloadMedia !== 'function' ||
                    !bridge || typeof bridge.beginBatch !== 'function') {
                    throw new Error('Telegram download support is unavailable. Reload Telegram and try again.');
                }

                const messages = await selection.getSelectedMessages();
                const songsById = new Map();
                (messages || []).forEach(function (message) {
                    const media = message && message.media;
                    const document = media && media.document;
                    const attrs = document && document.attributes;
                    const isSong = Array.isArray(attrs) && attrs.some(function (attribute) {
                        return attribute && attribute._ === 'documentAttributeAudio' && !attribute.voice;
                    });
                    if (isSong && document && document.id != null) {
                        songsById.set(String(document.id), {document: document, attributes: attrs});
                    }
                });
                const songs = Array.from(songsById.values());
                if (!songs.length) {
                    throw new Error('No downloadable songs selected. Select audio messages, not voice messages.');
                }

                batchId = 'telegram_' + Date.now() + '_' + Math.random().toString(36).slice(2, 10);
                const batchResult = bridge.beginBatch(bridgeToken, batchId, songs.length);
                if (batchResult !== 'started') {
                    if (batchResult === 'unauthorized') {
                        throw new Error('Telegram download bridge was not authorized. Reload Telegram and try again.');
                    }
                    if (batchResult === 'notification_permission') {
                        throw new Error('Allow notifications for PixelPlayer, then tap Download again.');
                    }
                    if (batchResult === 'notifications_disabled') {
                        throw new Error('Enable PixelPlayer notifications in Android settings, then try again.');
                    }
                    throw new Error('Could not start Telegram downloads. Please retry.');
                }
                batchStarted = true;

                for (let index = 0; index < songs.length; index++) {
                    const song = songs[index];
                    const document = song.document;
                    const documentId = String(document.id);
                    const audioAttribute = song.attributes.find(function (attribute) {
                        return attribute && attribute._ === 'documentAttributeAudio' && !attribute.voice;
                    });
                    const fileName = document.file_name ||
                        [audioAttribute && audioAttribute.performer, audioAttribute && audioAttribute.title]
                            .filter(Boolean).join(' - ') || ('Telegram audio ' + (index + 1));
                    const mimeType = document.mime_type || 'audio/mpeg';
                    const startResult = bridge.beginFile(
                        bridgeToken, documentId, fileName, mimeType, Number(document.size) || 0
                    );
                    if (startResult === 'duplicate') {
                        skipped++;
                        continue;
                    }
                    if (startResult !== 'started') {
                        failed++;
                        continue;
                    }

                    button.textContent = 'Downloading ' + (index + 1) + '/' + songs.length;
                    try {
                        const download = manager.downloadMedia({media: document});
                        if (download && typeof download.addNotifyListener === 'function') {
                            download.addNotifyListener(function (progress) {
                                bridge.progress(
                                    bridgeToken,
                                    documentId,
                                    Number(progress && progress.done) || 0,
                                    Number(progress && progress.total) || Number(document.size) || 0
                                );
                            });
                        }
                        const blob = await download;
                        if (!(blob instanceof Blob) || blob.size === 0) {
                            throw new Error('Telegram returned an empty audio file.');
                        }

                        const chunkSize = 192 * 1024;
                        let chunkIndex = 0;
                        for (let offset = 0; offset < blob.size; offset += chunkSize) {
                            const bytes = new Uint8Array(
                                await blob.slice(offset, Math.min(offset + chunkSize, blob.size)).arrayBuffer()
                            );
                            let binary = '';
                            for (let byteIndex = 0; byteIndex < bytes.length; byteIndex++) {
                                binary += String.fromCharCode(bytes[byteIndex]);
                            }
                            if (!bridge.writeChunk(bridgeToken, documentId, chunkIndex++, btoa(binary))) {
                                throw new Error('Android could not write the downloaded audio.');
                            }
                        }
                        if (!bridge.finishFile(bridgeToken, documentId)) {
                            throw new Error('Android could not publish the downloaded audio.');
                        }
                        saved++;
                    } catch (error) {
                        failed++;
                        bridge.failFile(bridgeToken, documentId, String(error && error.message || error));
                        console.error('[PixelPlayer] Telegram audio failed', documentId, error);
                    }
                }
                button.textContent = 'Saved ' + saved + ', failed ' + failed + ', skipped ' + skipped;
            } catch (error) {
                console.error('[PixelPlayer] Telegram batch download failed', error);
                button.textContent = error && error.message ? error.message : 'Telegram download failed';
            } finally {
                if (batchStarted) bridge.finishBatch(bridgeToken, batchId);
                setTimeout(function () {
                    button.disabled = false;
                    if (!button.textContent.startsWith('Saved ')) {
                        button.textContent = originalLabel;
                    }
                }, 5000);
            }
        });
        bar.appendChild(button);
    }

    const observer = new MutationObserver(installButton);
    observer.observe(document.documentElement, { childList: true, subtree: true });
    installButton();
})();
