// Full-duplex Binary Protocol v2 (with v1 fallback) live client.
// - Decodes multi-rect dirty patches in parallel and composites them in a single paint.
// - Sends compact "a<seq>" ACKs so server pipelines frames without stalling slow links.
// - Multiplexes remote input, hot config changes, keyframes, and clipboard push over
//   the same persistent WebSocket (zero per-click HTTP overhead).

const MAGIC_V2 = 0x50;
const VERSION_V2 = 2;
const FLAG_FULL = 0x01;
const FLAG_CRISP = 0x02;
const FLAG_WEBP = 0x04;
const FLAG_HEARTBEAT = 0x08;

export function openLive(url, canvas, callbacks) {
  const {
    onGeometry,
    onFailure,
    onClipboard,
    onPrivacy,
    onStats,
  } = typeof callbacks === "function"
    ? { onGeometry: callbacks, onFailure: arguments[3] }
    : callbacks;

  const socket = new WebSocket(url);
  socket.binaryType = "arraybuffer";
  const context = canvas.getContext("2d", { alpha: false, desynchronized: true });

  let stopped = false;
  let timer;
  let geometry = null;
  let drawing = Promise.resolve();
  let inputSeq = 1;
  const pendingInputs = new Map();

  let framesInWindow = 0;
  let bytesInWindow = 0;
  let windowStart = performance.now();

  function stop() {
    if (stopped) return;
    stopped = true;
    clearTimeout(timer);
    for (const { reject, timeout } of pendingInputs.values()) {
      clearTimeout(timeout);
      reject(new Error("Live connection closed."));
    }
    pendingInputs.clear();
    try {
      socket.close();
    } catch {
      /* ignore */
    }
  }

  function fail(expired = false) {
    if (stopped) return;
    stop();
    onFailure?.(expired);
  }

  function watchdog() {
    clearTimeout(timer);
    timer = setTimeout(() => fail(false), geometry ? 12000 : 6500);
  }

  function sendJson(obj) {
    if (stopped || socket.readyState !== WebSocket.OPEN) return false;
    socket.send(JSON.stringify(obj));
    return true;
  }

  async function drawV2(data) {
    const view = new DataView(data);
    const flags = view.getUint8(2);
    const rectCount = view.getUint8(3);
    const seq = view.getUint16(4);
    const width = view.getUint16(6);
    const height = view.getUint16(8);
    const monitorWidth = view.getUint16(10);
    const monitorHeight = view.getUint16(12);
    const monitorId = view.getUint8(14);
    const quality = view.getUint8(15);

    if ((flags & FLAG_HEARTBEAT) || rectCount === 0) {
      if (!stopped && socket.readyState === WebSocket.OPEN) socket.send(`a${seq}`);
      watchdog();
      return;
    }

    const mime = (flags & FLAG_WEBP) ? "image/webp" : "image/jpeg";
    const patches = [];
    let offset = 16;
    for (let i = 0; i < rectCount; i++) {
      const rx = view.getUint16(offset);
      const ry = view.getUint16(offset + 2);
      const rw = view.getUint16(offset + 4);
      const rh = view.getUint16(offset + 6);
      const len = view.getUint32(offset + 8);
      offset += 12;
      const slice = new Uint8Array(data, offset, len);
      offset += len;
      patches.push({
        x: rx,
        y: ry,
        w: rw,
        h: rh,
        promise: createImageBitmap(new Blob([slice], { type: mime })),
      });
    }

    const bitmaps = await Promise.all(patches.map((p) => p.promise));
    try {
      if (stopped) return;
      const changed =
        !geometry ||
        geometry.width !== width ||
        geometry.height !== height ||
        geometry.monitorWidth !== monitorWidth ||
        geometry.monitorHeight !== monitorHeight ||
        geometry.monitorId !== monitorId;
      if (changed) {
        if (!(flags & FLAG_FULL)) {
          sendJson({ t: "keyframe" });
          if (socket.readyState === WebSocket.OPEN) socket.send(`a${seq}`);
          watchdog();
          return;
        }
        canvas.width = width;
        canvas.height = height;
      }
      for (let i = 0; i < bitmaps.length; i++) {
        context.drawImage(bitmaps[i], patches[i].x, patches[i].y);
      }
      if (changed) {
        geometry = { width, height, monitorWidth, monitorHeight, monitorId, live: true };
        onGeometry?.(geometry);
      }
    } finally {
      for (const bmp of bitmaps) bmp.close();
    }

    if (!stopped && socket.readyState === WebSocket.OPEN) {
      socket.send(`a${seq}`);
    }
    framesInWindow += 1;
    bytesInWindow += data.byteLength;
    const now = performance.now();
    if (now - windowStart >= 900) {
      const dt = (now - windowStart) / 1000;
      onStats?.({
        fps: Math.round(framesInWindow / dt),
        kbps: Math.round(bytesInWindow / 1024 / dt),
        quality,
        crisp: Boolean(flags & FLAG_CRISP),
      });
      framesInWindow = 0;
      bytesInWindow = 0;
      windowStart = now;
    }
    watchdog();
  }

  async function drawV1(data) {
    if (data.byteLength) {
      const header = new DataView(data);
      const [width, height, monitorWidth, monitorHeight, monitorId, x, y] =
        Array.from({ length: 7 }, (_, i) => header.getUint16(i * 2));
      const bitmap = await createImageBitmap(
        new Blob([new Uint8Array(data, 14)], { type: "image/jpeg" }),
      );
      try {
        if (stopped) return;
        const changed =
          !geometry ||
          geometry.width !== width ||
          geometry.height !== height ||
          geometry.monitorWidth !== monitorWidth ||
          geometry.monitorHeight !== monitorHeight ||
          geometry.monitorId !== monitorId;
        if (changed) {
          if (x || y || bitmap.width !== width || bitmap.height !== height) {
            throw Error("Missing full frame");
          }
          canvas.width = width;
          canvas.height = height;
        }
        context.drawImage(bitmap, x, y);
        if (changed) {
          geometry = { width, height, monitorWidth, monitorHeight, monitorId, live: true };
          onGeometry?.(geometry);
        }
      } finally {
        bitmap.close();
      }
    }
    if (!stopped && socket.readyState === WebSocket.OPEN) {
      socket.send("ack");
    }
    watchdog();
  }

  function handleText(raw) {
    watchdog();
    try {
      const msg = JSON.parse(raw);
      if (msg.t === "in_ok") {
        const entry = pendingInputs.get(msg.id);
        if (entry) {
          clearTimeout(entry.timeout);
          pendingInputs.delete(msg.id);
          entry.resolve(true);
        }
      } else if (msg.t === "in_err") {
        const entry = pendingInputs.get(msg.id);
        if (entry) {
          clearTimeout(entry.timeout);
          pendingInputs.delete(msg.id);
          entry.reject(new Error(msg.error || "Command failed."));
        }
      } else if (msg.t === "clip") {
        onClipboard?.(msg);
      } else if (msg.t === "privacy") {
        onPrivacy?.(msg);
      }
    } catch {
      /* ignore malformed text */
    }
  }

  watchdog();
  socket.onmessage = ({ data }) => {
    if (typeof data === "string") {
      handleText(data);
      return;
    }
    drawing = drawing
      .then(() => {
        if (stopped) return;
        if (data.byteLength >= 16) {
          const dv = new DataView(data);
          if (dv.getUint8(0) === MAGIC_V2 && dv.getUint8(1) === VERSION_V2) {
            return drawV2(data);
          }
        }
        return drawV1(data);
      })
      .catch(() => fail(false));
  };
  socket.onclose = (event) => fail(event.code === 4401);
  socket.onerror = () => fail(false);

  return {
    stop,
    isOpen: () => !stopped && socket.readyState === WebSocket.OPEN,
    sendInput(payload) {
      if (stopped || socket.readyState !== WebSocket.OPEN) {
        return Promise.reject(new Error("Live socket not connected."));
      }
      const id = inputSeq++;
      return new Promise((resolve, reject) => {
        const timeout = setTimeout(() => {
          pendingInputs.delete(id);
          reject(new Error("Input timed out."));
        }, 8000);
        pendingInputs.set(id, { resolve, reject, timeout });
        sendJson({ t: "in", id, ...payload });
      });
    },
    setConfig(cfg) {
      return sendJson({ t: "cfg", ...cfg });
    },
    requestKeyframe() {
      return sendJson({ t: "keyframe" });
    },
    setPrivacy(enabled) {
      return sendJson({ t: "privacy", enabled: Boolean(enabled) });
    },
    readClipboard() {
      return sendJson({ t: "clip_read" });
    },
  };
}
