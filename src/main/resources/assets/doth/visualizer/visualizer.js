const viewport = document.getElementById('viewport');
const mapCanvas = document.getElementById('mapCanvas');
const gridCanvas = document.getElementById('gridCanvas');
const mapCtx = mapCanvas.getContext('2d', { alpha: false });
const gridCtx = gridCanvas.getContext('2d');
const hoverInfo = document.getElementById('hoverInfo');

const TILE_SAMPLES = 64;
const MIN_ZOOM = 1.5;
const MAX_ZOOM = 28;

let layer = 'polity';
let zoom = 3;
let camX = 0;
let camZ = 0;
let vpW = 1;
let vpH = 1;
let rafId = 0;
let drag = null;

const tileCache = new Map();
let metaSnapshot = null;

const SITE_INFO = {
    1: { name: 'SIEGE_KEEP (边关)', rgb: [255, 214, 102] },
    2: { name: 'FROST_VAULT (冰洞)', rgb: [180, 245, 255] },
    3: { name: 'SUNKEN_ARCHIVE (海岸)', rgb: [255, 140, 210] }
};

const EVENT_LABELS = {
    POLITY_RISE: '势力兴起',
    POLITY_FALL: '势力凋亡',
    FIGURE_RISE: '人物崛起',
    FIGURE_FALL: '人物颓败',
};

const HYPSO_STOPS = [
    { h: -420, rgb: [12, 34, 64] },    // 深海盆地
    { h: -100, rgb: [26, 76, 126] },   // OCEAN 上界 (-0.10)
    { h: -20,  rgb: [64, 146, 178] },  // COAST 上界 (-0.02)
    { h: 0,    rgb: [214, 200, 148] }, // 海平面滩涂
    { h: 90,   rgb: [104, 162, 86] },  // 低地平原
    { h: 190,  rgb: [66, 126, 68] },   // 丘陵林地
    { h: 260,  rgb: [168, 154, 106] }, // MOUNTAINS 下界 (+0.26)
    { h: 380,  rgb: [132, 118, 110] }, // 裸岩山地
    { h: 520,  rgb: [234, 240, 246] }, // 高山雪线
];

const MAX_IN_FLIGHT = 6;
let inFlightCount = 0;
const fetchQueue = [];

function sampleHypsoColor(h) {
    if (h <= HYPSO_STOPS[0].h) return HYPSO_STOPS[0].rgb;
    const last = HYPSO_STOPS[HYPSO_STOPS.length - 1];
    if (h >= last.h) return last.rgb;
    for (let i = 0; i < HYPSO_STOPS.length - 1; i++) {
        const a = HYPSO_STOPS[i];
        const b = HYPSO_STOPS[i + 1];
        if (h >= a.h && h <= b.h) {
            const t = (h - a.h) / Math.max(1e-6, b.h - a.h);
            return [
                a.rgb[0] + (b.rgb[0] - a.rgb[0]) * t,
                a.rgb[1] + (b.rgb[1] - a.rgb[1]) * t,
                a.rgb[2] + (b.rgb[2] - a.rgb[2]) * t,
            ];
        }
    }
    return last.rgb;
}

function ensureHeightmapCanvas(entry) {
    if (entry.heightCanvas) return entry.heightCanvas;
    const data = entry.raw;
    const hGrid = data?.h;
    const size = data?.size ?? 0;
    if (!Array.isArray(hGrid) || size < 2 || hGrid.length < size * size) {
        return null;
    }

    const off = document.createElement('canvas');
    off.width = size;
    off.height = size;
    const octx = off.getContext('2d');
    const img = octx.createImageData(size, size);
    const out = img.data;

    for (let y = 0; y < size; y++) {
        const row = y * size;
        const upRow = Math.max(0, y - 1) * size;
        const dnRow = Math.min(size - 1, y + 1) * size;
        for (let x = 0; x < size; x++) {
            const idx = row + x;
            const [r, g, b] = sampleHypsoColor(hGrid[idx]);
            const dx = hGrid[row + Math.min(size - 1, x + 1)] - hGrid[row + Math.max(0, x - 1)];
            const dy = hGrid[dnRow + x] - hGrid[upRow + x];
            const shade = Math.max(0.68, Math.min(1.28, 1.0 - (dx + dy) * 0.0022));

            const p = idx * 4;
            out[p] = Math.min(255, Math.round(r * shade));
            out[p + 1] = Math.min(255, Math.round(g * shade));
            out[p + 2] = Math.min(255, Math.round(b * shade));
            out[p + 3] = 255;
        }
    }
    octx.putImageData(img, 0, 0);
    entry.heightCanvas = off;
    return off;
}

function drawHeightmapOverlay(ctx, entry, x0, z0, tileW, tileH) {
    const off = ensureHeightmapCanvas(entry);
    if (!off) return;
    ctx.save();
    ctx.imageSmoothingEnabled = false;
    ctx.drawImage(off, x0, z0, tileW, tileH);
    ctx.restore();
}

function drawRoadsOverlay(ctx, data, step, x0, z0, tileW, tileH) {
    const roads = data?.roads;
    const size = data?.size ?? 0;
    if (!Array.isArray(roads) || roads.length === 0 || size <= 0) {
        return;
    }

    const spanChunks = size * Math.max(1, step);
    const scaleX = tileW / spanChunks;
    const scaleZ = tileH / spanChunks;
    const ox = data.ox ?? 0;
    const oz = data.oz ?? 0;

    ctx.save();
    ctx.beginPath();
    ctx.rect(x0, z0, tileW, tileH);
    ctx.clip();
    ctx.lineJoin = 'round';
    ctx.lineCap = 'round';

    for (const road of roads) {
        const pts = road?.points;
        if (!Array.isArray(pts) || pts.length < 2) continue;

        const vol = Math.max(0, Math.min(1, Number(road.volume ?? 0.6)));
        ctx.globalAlpha = 0.28 + vol * 0.72;

        ctx.beginPath();
        for (let i = 0; i < pts.length; i++) {
            const px = x0 + (pts[i][0] - ox) * scaleX;
            const py = z0 + (pts[i][1] - oz) * scaleZ;
            if (i === 0) ctx.moveTo(px, py);
            else ctx.lineTo(px, py);
        }

        ctx.setLineDash([]);
        ctx.strokeStyle = 'rgba(18, 16, 14, 0.55)';
        ctx.lineWidth = road.crossPolity ? 3.2 : 2.6;
        ctx.stroke();

        if (road.crossPolity) {
            ctx.setLineDash([5, 4]);
            ctx.strokeStyle = '#ffd166';
            ctx.lineWidth = 1.7;
        } else {
            ctx.setLineDash([]);
            ctx.strokeStyle = '#e6ccb2';
            ctx.lineWidth = 1.3;
        }
        ctx.stroke();
    }

    ctx.restore();
}

function renderEraFigures(figures) {
    if (!Array.isArray(figures) || figures.length === 0) {
        return '本纪元暂无关键人物记录';
    }
    return figures
        .map((f) => `[${EVENT_LABELS[f.eventType] || f.eventType}] ${f.title} ${f.name}`)
        .join('\n');
}

function hexToRgb(hex) {
    const v = parseInt(hex.slice(1), 16);
    return [(v >> 16) & 255, (v >> 8) & 255, v & 255];
}

function styleSignature() {
    const borders = document.getElementById('showBorders').checked ? 1 : 0;
    const sites = document.getElementById('showSites').checked ? 1 : 0;
    return `${layer}|${borders}|${sites}`;
}

function syncViewportSize() {
    const rect = viewport.getBoundingClientRect();
    vpW = Math.max(1, Math.round(rect.width));
    vpH = Math.max(1, Math.round(rect.height));
    const dpr = window.devicePixelRatio || 1;
    for (const c of [mapCanvas, gridCanvas]) {
        c.width = Math.round(vpW * dpr);
        c.height = Math.round(vpH * dpr);
    }
    mapCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
    gridCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
    scheduleDraw();
    requestVisibleTiles();
}

function scheduleDraw() {
    if (rafId) return;
    rafId = requestAnimationFrame(() => {
        rafId = 0;
        renderFrame();
    });
}

function pruneFarTiles(visibleCount) {
    const maxKeep = Math.max(600, visibleCount * 3);
    if (tileCache.size <= maxKeep) return;
    const candidates = [];
    for (const [key, entry] of tileCache.entries()) {
        const cx = (entry.tx + 0.5) * TILE_SAMPLES;
        const cz = (entry.tz + 0.5) * TILE_SAMPLES;
        candidates.push({ key, distSq: (cx - camX) ** 2 + (cz - camZ) ** 2 });
    }
    candidates.sort((a, b) => b.distSq - a.distSq);
    for (let i = 0; i < tileCache.size - maxKeep; i++) {
        tileCache.delete(candidates[i].key);
    }
}

function pumpFetchQueue() {
    while (inFlightCount < MAX_IN_FLIGHT && fetchQueue.length > 0) {
        const job = fetchQueue.shift();
        const existing = tileCache.get(job.key);
        if (!existing || existing.started) {
            continue;
        }
        existing.started = true;
        inFlightCount++;
        fetch(job.url)
            .then(r => {
                if (!r.ok) throw new Error(`HTTP ${r.status}`);
                return r.json();
            })
            .then(json => {
                existing.raw = json;
                if (json.eraCount) {
                    const eraInput = document.getElementById('era');
                    const targetMax = String(Math.max(0, json.eraCount - 1));
                    if (eraInput.max !== targetMax) {
                        eraInput.max = targetMax;
                    }
                    if (Number(eraInput.value) > Number(targetMax)) {
                        eraInput.value = targetMax;
                        document.getElementById('eraVal').textContent = targetMax;
                    }
                }
                if (!metaSnapshot) {
                    metaSnapshot = json;
                    renderLegend();
                }
                ensureTileCanvas(existing);
                if (hoverInfo.textContent === '正在加载无限瓦片...') {
                    hoverInfo.textContent = '就绪：移动鼠标查看区块信息，拖拽平移，滚轮缩放';
                }
                scheduleDraw();
            })
            .catch(err => {
                tileCache.delete(job.key);
                hoverInfo.textContent = `瓦片加载失败: ${err.message}`;
            })
            .finally(() => {
                inFlightCount--;
                pumpFetchQueue();
            });
    }
}

function requestVisibleTiles() {
    const seed = document.getElementById('seed').value;
    const era = document.getElementById('era').value;
    document.getElementById('eraVal').textContent = era;

    const minTx = Math.floor((camX - vpW / (2 * zoom)) / TILE_SAMPLES);
    const maxTx = Math.floor((camX + vpW / (2 * zoom)) / TILE_SAMPLES);
    const minTz = Math.floor((camZ - vpH / (2 * zoom)) / TILE_SAMPLES);
    const maxTz = Math.floor((camZ + vpH / (2 * zoom)) / TILE_SAMPLES);
    const visibleCount = (maxTx - minTx + 1) * (maxTz - minTz + 1);

    const newJobs = [];
    for (let tz = minTz; tz <= maxTz; tz++) {
        for (let tx = minTx; tx <= maxTx; tx++) {
            const key = `${seed}|${era}|${tx}|${tz}`;
            if (tileCache.has(key)) continue;

            const entry = { raw: null, canvas: null, builtSig: '', tx, tz, heightCanvas: null, started: false };
            tileCache.set(key, entry);
            const cx = (tx + 0.5) * TILE_SAMPLES;
            const cz = (tz + 0.5) * TILE_SAMPLES;
            newJobs.push({
                key,
                distSq: (cx - camX) ** 2 + (cz - camZ) ** 2,
                url: `/api/chunks?seed=${encodeURIComponent(seed)}&ox=${tx * TILE_SAMPLES}&oz=${tz * TILE_SAMPLES}&size=${TILE_SAMPLES}&era=${era}`
            });
        }
    }
    newJobs.sort((a, b) => a.distSq - b.distSq);
    fetchQueue.push(...newJobs);
    pumpFetchQueue();
    pruneFarTiles(visibleCount);
}

function pixelKeyAt(snapshot, i) {
    if (layer === 'biome') return `B:${snapshot.b[i]}`;
    if (layer === 'culture') return snapshot.c[i] >= 0 ? `C:${snapshot.cultures[snapshot.c[i]].id}` : '';
    return snapshot.p[i] >= 0 ? `P:${snapshot.polities[snapshot.p[i]].id}` : '';
}

function styleSignature() {
    const borders = document.getElementById('showBorders').checked ? 1 : 0;
    const sites = document.getElementById('showSites').checked ? 1 : 0;
    const contours = document.getElementById('showContours').checked ? 1 : 0;
    return `${layer}|${borders}|${sites}|${contours}`;
}

function ensureTileCanvas(entry) {
    const sig = styleSignature();
    if (!entry.raw || entry.builtSig === sig) return entry.canvas;

    const snapshot = entry.raw;
    const size = snapshot.size;
    const c = document.createElement('canvas');
    c.width = size;
    c.height = size;
    const ctx = c.getContext('2d');
    const img = ctx.createImageData(size, size);
    const buf = img.data;

    const showBorders = document.getElementById('showBorders').checked;
    const showSites = document.getElementById('showSites').checked;
    const showContours = document.getElementById('showContours').checked;
    const biomeRgb = snapshot.biomesMeta.map(b => hexToRgb(b.color));
    const cultureRgb = snapshot.cultures.map(x => hexToRgb(x.color));
    const polityRgb = snapshot.polities.map(x => hexToRgb(x.color));

    for (let dz = 0; dz < size; dz++) {
        for (let dx = 0; dx < size; dx++) {
            const i = dz * size + dx;
            const bRgb = biomeRgb[snapshot.b[i]];
            let r = bRgb[0], g = bRgb[1], b = bRgb[2];
            let a = showContours ? 0 : 255;

            if (layer === 'culture') {
                const cid = snapshot.c[i];
                if (cid >= 0) {
                    const cRgb = cultureRgb[cid];
                    if (showContours) {
                        r = cRgb[0]; g = cRgb[1]; b = cRgb[2];
                        a = 115;
                    } else {
                        r = (r * 0.35 + cRgb[0] * 0.65) | 0;
                        g = (g * 0.35 + cRgb[1] * 0.65) | 0;
                        b = (b * 0.35 + cRgb[2] * 0.65) | 0;
                    }
                } else if (!showContours) {
                    r = (r * 0.58) | 0; g = (g * 0.58) | 0; b = (b * 0.58) | 0;
                }
            } else if (layer === 'polity') {
                const pid = snapshot.p[i];
                if (pid >= 0) {
                    const pRgb = polityRgb[pid];
                    if (showContours) {
                        r = pRgb[0]; g = pRgb[1]; b = pRgb[2];
                        a = 120;
                    } else {
                        r = (r * 0.3 + pRgb[0] * 0.7) | 0;
                        g = (g * 0.3 + pRgb[1] * 0.7) | 0;
                        b = (b * 0.3 + pRgb[2] * 0.7) | 0;
                    }
                } else if (!showContours) {
                    r = (r * 0.58) | 0; g = (g * 0.58) | 0; b = (b * 0.58) | 0;
                }
            }

            if (showBorders && dx > 0 && dz > 0) {
                const k = pixelKeyAt(snapshot, i);
                const kl = pixelKeyAt(snapshot, i - 1);
                const ku = pixelKeyAt(snapshot, i - size);
                if (k !== kl || k !== ku) {
                    if (k && (kl || ku) && (k !== kl && kl || k !== ku && ku)) {
                        r = 248; g = 250; b = 252;
                        a = 255;
                    } else {
                        r = 226; g = 232; b = 240;
                        a = Math.max(a, 185);
                    }
                }
            }

            if (showSites && snapshot.s[i] > 0) {
                const sRgb = SITE_INFO[snapshot.s[i]].rgb;
                r = sRgb[0]; g = sRgb[1]; b = sRgb[2];
                a = 255;
            }

            const o = i * 4;
            buf[o] = r; buf[o + 1] = g; buf[o + 2] = b; buf[o + 3] = a;
        }
    }

    ctx.putImageData(img, 0, 0);
    entry.canvas = c;
    entry.builtSig = sig;
    return c;
}

function renderFrame() {
    document.getElementById('zoomLabel').textContent = `${zoom.toFixed(2)}px/Chunk`;
    mapCtx.fillStyle = '#0c0f14';
    mapCtx.fillRect(0, 0, vpW, vpH);
    mapCtx.imageSmoothingEnabled = false;

    const seed = document.getElementById('seed').value;
    const era = document.getElementById('era').value;
    const prefix = `${seed}|${era}|`;
    const showContours = document.getElementById('showContours').checked;
    const showRoads = document.getElementById('showRoads').checked;
    const currentStep = typeof entryStepFromZoom === 'function' ? entryStepFromZoom() : 1;

    gridCtx.clearRect(0, 0, vpW, vpH);

    const entries = [];
    for (const [key, entry] of tileCache.entries()) {
        if (!entry.raw || !key.startsWith(prefix)) continue;
        if ((entry.step ?? 1) !== currentStep) continue;
        entries.push(entry);
    }
    entries.sort((a, b) => (a.raw.oz - b.raw.oz) || (a.raw.ox - b.raw.ox));

    for (const entry of entries) {
        const tileImg = ensureTileCanvas(entry);
        const spanChunks = entry.spanChunks ?? (entry.raw.size * (entry.step ?? 1));
        const x0 = Math.round(vpW / 2 + (entry.raw.ox - camX) * zoom);
        const z0 = Math.round(vpH / 2 + (entry.raw.oz - camZ) * zoom);
        const x1 = Math.round(vpW / 2 + (entry.raw.ox + spanChunks - camX) * zoom);
        const z1 = Math.round(vpH / 2 + (entry.raw.oz + spanChunks - camZ) * zoom);
        if (x1 < 0 || z1 < 0 || x0 > vpW || z0 > vpH) continue;

        const tileW = x1 - x0;
        const tileH = z1 - z0;

        if (showContours) {
            drawHeightmapOverlay(mapCtx, entry, x0, z0, tileW, tileH);
        }
        mapCtx.save();
        mapCtx.drawImage(tileImg, x0, z0, tileW, tileH);
        mapCtx.restore();

        if (showRoads) {
            drawRoadsOverlay(gridCtx, entry.raw, spanChunks / entry.raw.size, x0, z0, tileW, tileH);
        }
    }

    if (document.getElementById('showGrid').checked) {
        drawGridOverlay();
    }
    if (document.getElementById('showSites').checked) {
        for (const entry of entries) {
            for (const s of entry.raw.settlements || []) {
                const sx = vpW / 2 + (s.cx - camX) * zoom;
                const sz = vpH / 2 + (s.cz - camZ) * zoom;
                if (sx < -12 || sz < -12 || sx > vpW + 12 || sz > vpH + 12) continue;
                gridCtx.beginPath();
                gridCtx.arc(sx, sz, s.active ? 5 : 3.8, 0, Math.PI * 2);
                if (s.active) {
                    gridCtx.fillStyle = s.color;
                    gridCtx.fill();
                    gridCtx.lineWidth = 1.6;
                    gridCtx.strokeStyle = '#0f172a';
                    gridCtx.stroke();
                } else {
                    gridCtx.lineWidth = 1.5;
                    gridCtx.strokeStyle = '#94a3b8';
                    gridCtx.stroke();
                }
            }
        }
    }
}

function drawGridOverlay() {
    const minX = Math.floor(camX - vpW / (2 * zoom));
    const maxX = Math.ceil(camX + vpW / (2 * zoom));
    const minZ = Math.floor(camZ - vpH / (2 * zoom));
    const maxZ = Math.ceil(camZ + vpH / (2 * zoom));
    const major = 16;
    gridCtx.beginPath();
    gridCtx.strokeStyle = 'rgba(255, 255, 255, 0.22)';
    gridCtx.lineWidth = 1;
    for (let cx = Math.floor(minX / major) * major; cx <= maxX; cx += major) {
        const sx = Math.round(vpW / 2 + (cx - camX) * zoom) + 0.5;
        gridCtx.moveTo(sx, 0);
        gridCtx.lineTo(sx, vpH);
    }
    for (let cz = Math.floor(minZ / major) * major; cz <= maxZ; cz += major) {
        const sz = Math.round(vpH / 2 + (cz - camZ) * zoom) + 0.5;
        gridCtx.moveTo(0, sz);
        gridCtx.lineTo(vpW, sz);
    }
    gridCtx.stroke();
}

function renderLegend() {
    if (!metaSnapshot) return;
    const box = document.getElementById('legend');
    box.innerHTML = '';
    for (const b of metaSnapshot.biomesMeta) {
        const el = document.createElement('span');
        el.className = 'chip';
        el.innerHTML = `<span class="dot" style="background:${b.color}"></span>${b.name}`;
        box.appendChild(el);
    }
    for (const info of Object.values(SITE_INFO)) {
        const hex = '#' + info.rgb.map(v => v.toString(16).padStart(2, '0')).join('');
        const el = document.createElement('span');
        el.className = 'chip';
        el.innerHTML = `<span class="dot" style="background:${hex}"></span>${info.name}`;
        box.appendChild(el);
    }
}

function screenToChunk(clientX, clientY) {
    const rect = viewport.getBoundingClientRect();
    return {
        x: camX + (clientX - rect.left - vpW / 2) / zoom,
        z: camZ + (clientY - rect.top - vpH / 2) / zoom
    };
}

viewport.addEventListener('wheel', e => {
    e.preventDefault();
    const anchor = screenToChunk(e.clientX, e.clientY);
    zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom * (e.deltaY < 0 ? 1.2 : 1 / 1.2)));
    const after = screenToChunk(e.clientX, e.clientY);
    camX += anchor.x - after.x;
    camZ += anchor.z - after.z;
    scheduleDraw();
    requestVisibleTiles();
}, { passive: false });

viewport.addEventListener('pointerdown', e => {
    if (e.target.closest('.overlay') || e.button !== 0) return;
    drag = { id: e.pointerId, x: e.clientX, y: e.clientY, startCamX: camX, startCamZ: camZ, moved: false };
    viewport.setPointerCapture(e.pointerId);
});

viewport.addEventListener('pointermove', e => {
    if (drag && drag.id === e.pointerId) {
        const dxPx = e.clientX - drag.x;
        const dyPx = e.clientY - drag.y;
        if (!drag.moved && Math.hypot(dxPx, dyPx) < 3) return;
        drag.moved = true;
        viewport.classList.add('dragging');
        camX = drag.startCamX - dxPx / zoom;
        camZ = drag.startCamZ - dyPx / zoom;
        scheduleDraw();
        requestVisibleTiles();
        return;
    }
    const pos = screenToChunk(e.clientX, e.clientY);
    const cx = Math.floor(pos.x);
    const cz = Math.floor(pos.z);
    const tx = Math.floor(cx / TILE_SAMPLES);
    const tz = Math.floor(cz / TILE_SAMPLES);
    const entry = tileCache.get(`${document.getElementById('seed').value}|${document.getElementById('era').value}|${tx}|${tz}`);
    if (!entry || !entry.raw) {
        hoverInfo.textContent = `Chunk (${cx}, ${cz}) | Block (${cx * 16}, ${cz * 16})`;
        return;
    }
    const i = (cz - entry.raw.oz) * entry.raw.size + (cx - entry.raw.ox);
    const h = Array.isArray(entry.raw.h) ? entry.raw.h[i] : '-';
    const biome = entry.raw.biomesMeta[entry.raw.b[i]].name;
    const cul = entry.raw.c[i] >= 0 ? `${entry.raw.cultures[entry.raw.c[i]].name} ${entry.raw.cultures[entry.raw.c[i]].ipa}` : '无主荒野';
    const pol = entry.raw.p[i] >= 0 ? entry.raw.polities[entry.raw.p[i]].name : '无主荒野';
    const site = entry.raw.s[i] > 0 ? SITE_INFO[entry.raw.s[i]].name : '无';
    hoverInfo.textContent = `Chunk (${cx}, ${cz}) | Block (${cx * 16}, ${cz * 16}) | 高度h: ${h} | 群系: ${biome} | 文化: ${cul} | Polity: ${pol} | 遗迹: ${site}`;
});

function endDrag(e) {
    if (!drag || drag.id !== e.pointerId) return;
    const wasMoved = drag.moved;
    drag = null;
    viewport.classList.remove('dragging');
    if (wasMoved) requestVisibleTiles();
}
viewport.addEventListener('pointerup', endDrag);
viewport.addEventListener('pointercancel', endDrag);

function resetWorldData() {
    fetchQueue.length = 0;
    metaSnapshot = null;
    tileCache.clear();
    requestVisibleTiles();
    scheduleDraw();
}

document.querySelectorAll('.layer').forEach(btn => {
    btn.onclick = () => {
        document.querySelectorAll('.layer').forEach(b => b.classList.remove('active'));
        btn.classList.add('active');
        layer = btn.dataset.layer;
        scheduleDraw();
    };
});
document.getElementById('resetView').onclick = () => {
    camX = 0; camZ = 0; zoom = 3;
    requestVisibleTiles();
    scheduleDraw();
};
let eraTimer = 0;
document.getElementById('era').oninput = () => {
    document.getElementById('eraVal').textContent = document.getElementById('era').value;
    scheduleDraw();
    clearTimeout(eraTimer);
    eraTimer = setTimeout(requestVisibleTiles, 120);
};
document.getElementById('seed').onchange = resetWorldData;
document.getElementById('showBorders').onchange = scheduleDraw;
document.getElementById('showSites').onchange = scheduleDraw;
document.getElementById('showGrid').onchange = scheduleDraw;
document.getElementById('rand').onclick = () => {
    document.getElementById('seed').value = Math.floor(Math.random() * 900000000) + 100000;
    resetWorldData();
};
document.getElementById('showContours').onchange = scheduleDraw;
document.getElementById('showRoads').onchange = scheduleDraw;

window.addEventListener('resize', syncViewportSize);
syncViewportSize();
