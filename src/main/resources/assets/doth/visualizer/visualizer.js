const viewport = document.getElementById('viewport');
const mapCanvas = document.getElementById('mapCanvas');
const gridCanvas = document.getElementById('gridCanvas');
const mapCtx = mapCanvas.getContext('2d', { alpha: false });
const gridCtx = gridCanvas.getContext('2d');
const hoverInfo = document.getElementById('hoverInfo');
const chroniclePanel = document.getElementById('chroniclePanel');
const toggleChronicleBtn = document.getElementById('toggleChronicle');

const TILE_SAMPLES = 64;
const MIN_ZOOM = 0.02;
const MAX_ZOOM = 64;
const YEARS_PER_STEP = 10;
const POLZE_PER_LEIR = 64;

const POLITY_TIER_LABELS = {
    SETTLEMENT: '聚落',
    CITY_STATE: '城邦',
    STATE: '国家',
    LEAGUE: '城邦联盟'
};

const CULTURE_TIER_LABELS = {
    LOCAL_CULTURE: '原生文化',
    NATION_PEOPLE: '民族'
};

const EVENT_LABELS = {
    CITY_STATE_FORMED: '城邦建立',
    STATE_FORMED: '国家统一',
    LEAGUE_FORMED: '联盟缔结',
    NATION_PEOPLE_EMERGED: '民族凝聚',
    GOD_DEMON_RITUAL: '神魔改地',
    EPOCHAL_COLLAPSE: '历史级凋亡',
    EPOCHAL_CLIMATE_SHIFT: '历史级剧变'
};

function clamp(v, min, max) {
    return Math.max(min, Math.min(max, v));
}

function formatStepLabel(step) {
    const s = Math.max(0, Number(step) || 0);
    return `第 ${s} 轮 · ${s * YEARS_PER_STEP} 年`;
}

function formatGameLength(chunks) {
    const polze = Math.max(0, Math.abs(chunks));
    if (polze < POLZE_PER_LEIR) {
        return `${Math.round(polze)} polze`;
    }
    const leir = polze / POLZE_PER_LEIR;
    return leir < 10 ? `${leir.toFixed(1)} leir` : `${Math.round(leir)} leir`;
}

function entryStepFromZoom() {
    if (zoom < 0.06) return 64;
    if (zoom < 0.12) return 32;
    if (zoom < 0.24) return 16;
    if (zoom < 0.45) return 8;
    if (zoom < 0.9) return 4;
    if (zoom < 1.6) return 2;
    return 1;
}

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

const HYPSO_STOPS = [
    { h: -420, rgb: [10, 30, 72] },
    { h: -160, rgb: [24, 76, 146] },
    { h: -21,  rgb: [88, 174, 224] },
    { h: -20,  rgb: [58, 138, 72] },
    { h: 110,  rgb: [96, 158, 78] },
    { h: 210,  rgb: [176, 138, 74] },
    { h: 330,  rgb: [122, 86, 56] },
    { h: 480,  rgb: [240, 244, 250] },
];

const MAX_IN_FLIGHT = 6;
let requestEpoch = 0;
const activeControllers = new Set();
const fetchQueue = [];
let globalBiomesMeta = null;
let spawnRequestSeq = 0;

function centerOnSpawn() {
    const seed = document.getElementById('seed').value;
    const seq = ++spawnRequestSeq;
    return fetch(`/api/spawn?seed=${encodeURIComponent(seed)}`)
        .then(r => {
            if (!r.ok) throw new Error(`HTTP ${r.status}`);
            return r.json();
        })
        .then(pos => {
            if (seq !== spawnRequestSeq) return;
            camX = Number(pos.cx) || 0;
            camZ = Number(pos.cz) || 0;
            requestVisibleTiles();
            scheduleDraw();
            loadWorldSummary();
        })
        .catch(() => {
            if (seq !== spawnRequestSeq) return;
            requestVisibleTiles();
            scheduleDraw();
        });
}

function ensureBiomesMetaLoaded() {
    if (globalBiomesMeta) return Promise.resolve(globalBiomesMeta);
    return fetch('/api/meta')
        .then(r => {
            if (!r.ok) throw new Error(`HTTP ${r.status}`);
            return r.json();
        })
        .then(json => {
            globalBiomesMeta = json.biomesMeta || [];
            renderLegend();
            scheduleDraw();
            return globalBiomesMeta;
        });
}

function escapeHtml(text) {
    return String(text ?? '')
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;');
}

function loadWorldSummary() {
    if (!chroniclePanel.classList.contains('open')) return;
    const seed = document.getElementById('seed').value;
    const ox = Math.floor(camX) - 256;
    const oz = Math.floor(camZ) - 256;
    chroniclePanel.textContent = '正在读取世界摘要与编年史...';
    fetch(`/api/world?seed=${encodeURIComponent(seed)}&ox=${ox}&oz=${oz}&span=512`)
        .then(r => {
            if (!r.ok) throw new Error(`HTTP ${r.status}`);
            return r.json();
        })
        .then(summary => {
            const polities = Array.isArray(summary.polities) ? summary.polities : [];
            const cultures = Array.isArray(summary.cultures) ? summary.cultures : [];
            const chronicles = Array.isArray(summary.chronicles) ? summary.chronicles : [];

            const polityItems = polities.slice(0, 12).map(p => {
                const label = POLITY_TIER_LABELS[p.tier] || p.tier;
                const radiusText = formatGameLength((p.influenceRadiusChunks || 0) * 2);
                return `<li>[${escapeHtml(label)}] ${escapeHtml(p.polityId)}（聚落 ${p.activeSettlementCount} · 跨度 ${radiusText}）</li>`;
            }).join('');

            const cultureItems = cultures.slice(0, 12).map(c => {
                const label = CULTURE_TIER_LABELS[c.tier] || c.tier;
                return `<li>[${escapeHtml(label)}] ${escapeHtml(c.name)} ${escapeHtml(c.ipa)}</li>`;
            }).join('');

            const chronicleItems = chronicles.slice(0, 30).map(ch => {
                const cat = EVENT_LABELS[ch.category] || ch.category;
                return `<li>${ch.year}年 [${escapeHtml(cat)}] ${escapeHtml(ch.description)}</li>`;
            }).join('');

            chroniclePanel.innerHTML =
                `<div><strong>创世</strong>：${summary.creationTicks} 轮（${(summary.creationYears / 1e8).toFixed(2)} 亿年）</div>`
                + `<div><strong>文明</strong>：${summary.civilizationSteps} 轮（${summary.civilizationYears} 年）</div>`
                + `<h4>文化与民族 (${cultures.length})</h4><ul>${cultureItems || '<li>暂无</li>'}</ul>`
                + `<h4>政体层级 (${polities.length})</h4><ul>${polityItems || '<li>暂无</li>'}</ul>`
                + `<h4>编年史 (${chronicles.length})</h4><ul>${chronicleItems || '<li>暂无重大事件</li>'}</ul>`;
        })
        .catch(err => {
            chroniclePanel.textContent = `加载摘要失败: ${err.message}`;
        });
}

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
        for (let x = 0; x < size; x++) {
            const idx = row + x;
            const [r, g, b] = sampleHypsoColor(hGrid[idx]);
            const xL = Math.max(0, x - 1);
            const xR = Math.min(size - 1, x + 1);
            const yU = Math.max(0, y - 1);
            const yD = Math.min(size - 1, y + 1);
            const dx = (hGrid[row + xR] - hGrid[row + xL]) * (2 / (xR - xL));
            const dy = (hGrid[yD * size + x] - hGrid[yU * size + x]) * (2 / (yD - yU));
            const shade = clamp(1.0 - (dx + dy) * 0.0022, 0.68, 1.28);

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

function isCivilizationEnabled() {
    return document.getElementById('showSettlementRanges').checked
        || document.getElementById('showCulture').checked
        || document.getElementById('showRoads').checked
        || document.getElementById('showSites').checked;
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

        const vol = clamp(Number(road.volume ?? 0.6), 0, 1);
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

function hexToRgb(hex) {
    const v = parseInt(hex.slice(1), 16);
    return [(v >> 16) & 255, (v >> 8) & 255, v & 255];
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

function onCivLayerChange() {
    requestVisibleTiles();
    scheduleDraw();
}

function pruneFarTiles(visibleCount) {
    const maxKeep = Math.max(600, visibleCount * 3);
    if (tileCache.size <= maxKeep) return;
    const candidates = [];
    for (const [key, entry] of tileCache.entries()) {
        const span = entry.spanChunks ?? TILE_SAMPLES;
        const cx = (entry.tx + 0.5) * span;
        const cz = (entry.tz + 0.5) * span;
        candidates.push({ key, distSq: (cx - camX) ** 2 + (cz - camZ) ** 2 });
    }
    candidates.sort((a, b) => b.distSq - a.distSq);
    for (let i = 0; i < tileCache.size - maxKeep; i++) {
        tileCache.delete(candidates[i].key);
    }
}

function cancelPendingFetches() {
    requestEpoch++;
    fetchQueue.length = 0;
    for (const ctrl of activeControllers) {
        ctrl.abort();
    }
    activeControllers.clear();
}

let activeStep = entryStepFromZoom();

function pumpFetchQueue() {
    const epoch = requestEpoch;
    while (activeControllers.size < MAX_IN_FLIGHT && fetchQueue.length > 0) {
        const job = fetchQueue.shift();
        if (job.epoch !== epoch) {
            continue;
        }
        const existing = tileCache.get(job.key);
        if (!existing || existing.started) {
            continue;
        }
        existing.started = true;

        const controller = new AbortController();
        activeControllers.add(controller);

        fetch(job.url, { signal: controller.signal })
            .then(r => {
                if (!r.ok) throw new Error(`HTTP ${r.status}`);
                return r.json();
            })
            .then(json => {
                if (job.epoch !== requestEpoch) return;
                existing.raw = json;
                if (json.eraCount) {
                    const eraInput = document.getElementById('era');
                    const targetMax = String(Math.max(0, json.eraCount - 1));
                    if (eraInput.max !== targetMax) {
                        eraInput.max = targetMax;
                    }
                    if (Number(eraInput.value) > Number(targetMax)) {
                        eraInput.value = targetMax;
                    }
                    document.getElementById('eraVal').textContent = formatStepLabel(eraInput.value);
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
                if (err.name === 'AbortError' || job.epoch !== requestEpoch) {
                    return;
                }
                tileCache.delete(job.key);
                hoverInfo.textContent = `瓦片加载失败: ${err.message}`;
            })
            .finally(() => {
                activeControllers.delete(controller);
                if (job.epoch === requestEpoch) {
                    pumpFetchQueue();
                }
            });
    }
}

function requestVisibleTiles() {
    const seed = document.getElementById('seed').value;
    const era = document.getElementById('era').value;
    document.getElementById('eraVal').textContent = formatStepLabel(era);

    const step = entryStepFromZoom();
    if (step !== activeStep) {
        activeStep = step;
        cancelPendingFetches();
        for (const [k, v] of tileCache.entries()) {
            if (!v.raw) {
                tileCache.delete(k);
            }
        }
    }

    const civ = isCivilizationEnabled() ? 1 : 0;
    const spanChunks = TILE_SAMPLES * step;

    const minTx = Math.floor((camX - vpW / (2 * zoom)) / spanChunks);
    const maxTx = Math.floor((camX + vpW / (2 * zoom)) / spanChunks);
    const minTz = Math.floor((camZ - vpH / (2 * zoom)) / spanChunks);
    const maxTz = Math.floor((camZ + vpH / (2 * zoom)) / spanChunks);
    const visibleCount = (maxTx - minTx + 1) * (maxTz - minTz + 1);

    const newJobs = [];
    for (let tz = minTz; tz <= maxTz; tz++) {
        for (let tx = minTx; tx <= maxTx; tx++) {
            const key = `${seed}|${era}|${step}|${civ}|${tx}|${tz}`;
            const cached = tileCache.get(key);
            if (cached && (cached.raw || cached.started)) continue;

            const entry = cached || {
                raw: null,
                canvas: null,
                builtSig: '',
                tx,
                tz,
                step,
                spanChunks,
                heightCanvas: null,
                started: false
            };
            tileCache.set(key, entry);
            const cx = (tx + 0.5) * spanChunks;
            const cz = (tz + 0.5) * spanChunks;
            newJobs.push({
                key,
                epoch: requestEpoch,
                distSq: (cx - camX) ** 2 + (cz - camZ) ** 2,
                url: `/api/chunks?seed=${encodeURIComponent(seed)}&ox=${tx * spanChunks}&oz=${tz * spanChunks}&size=${TILE_SAMPLES}&step=${step}&era=${era}&meta=0&civ=${civ}`
            });
        }
    }
    newJobs.sort((a, b) => a.distSq - b.distSq);
    fetchQueue.push(...newJobs);
    pumpFetchQueue();
    pruneFarTiles(visibleCount);
}

function styleSignature() {
    const biome = document.getElementById('showBiome').checked ? 1 : 0;
    const territory = document.getElementById('showSettlementRanges').checked ? 1 : 0;
    const culture = document.getElementById('showCulture').checked ? 1 : 0;
    const borders = document.getElementById('showBorders').checked ? 1 : 0;
    const sites = document.getElementById('showSites').checked ? 1 : 0;
    return `${biome}|${territory}|${culture}|${borders}|${sites}`;
}

function pixelKeyAt(snapshot, i) {
    if (document.getElementById('showSettlementRanges').checked) {
        return snapshot.p[i] >= 0 ? `P:${snapshot.polities[snapshot.p[i]].id}` : '';
    }
    if (document.getElementById('showCulture').checked) {
        return snapshot.c[i] >= 0 ? `C:${snapshot.cultures[snapshot.c[i]].id}` : '';
    }
    if (document.getElementById('showBiome').checked) {
        return `B:${snapshot.b[i]}`;
    }
    return '';
}

function ensureTileCanvas(entry) {
    const sig = styleSignature();
    if (!entry.raw || !globalBiomesMeta || entry.builtSig === sig) return entry.canvas;

    const snapshot = entry.raw;
    const size = snapshot.size;
    const c = document.createElement('canvas');
    c.width = size;
    c.height = size;
    const ctx = c.getContext('2d');
    const img = ctx.createImageData(size, size);
    const buf = img.data;

    const showBiome = document.getElementById('showBiome').checked;
    const showTerritory = document.getElementById('showSettlementRanges').checked;
    const showCulture = document.getElementById('showCulture').checked;
    const showBorders = document.getElementById('showBorders').checked;
    const showSites = document.getElementById('showSites').checked;
    const biomeRgb = globalBiomesMeta.map(b => hexToRgb(b.color));
    const cultureRgb = snapshot.cultures.map(x => hexToRgb(x.color));
    const polityRgb = snapshot.polities.map(x => hexToRgb(x.color));

    for (let dz = 0; dz < size; dz++) {
        for (let dx = 0; dx < size; dx++) {
            const i = dz * size + dx;
            const bRgb = biomeRgb[snapshot.b[i]] || [60, 70, 85];

            let r = bRgb[0], g = bRgb[1], b = bRgb[2];
            let a = showBiome ? 255 : 0;

            if (showCulture) {
                const cid = snapshot.c[i];
                if (cid >= 0) {
                    const cRgb = cultureRgb[cid];
                    if (a > 0) {
                        r = (r * 0.35 + cRgb[0] * 0.65) | 0;
                        g = (g * 0.35 + cRgb[1] * 0.65) | 0;
                        b = (b * 0.35 + cRgb[2] * 0.65) | 0;
                    } else {
                        r = cRgb[0]; g = cRgb[1]; b = cRgb[2];
                        a = 115;
                    }
                }
            }

            if (showTerritory) {
                const pid = snapshot.p[i];
                if (pid >= 0) {
                    const pRgb = polityRgb[pid];
                    if (a > 0) {
                        r = (r * 0.3 + pRgb[0] * 0.7) | 0;
                        g = (g * 0.3 + pRgb[1] * 0.7) | 0;
                        b = (b * 0.3 + pRgb[2] * 0.7) | 0;
                    } else {
                        r = pRgb[0]; g = pRgb[1]; b = pRgb[2];
                        a = 120;
                    }
                }
            }

            if (showBorders && dx > 0 && dz > 0) {
                const k = pixelKeyAt(snapshot, i);
                const kl = pixelKeyAt(snapshot, i - 1);
                const ku = pixelKeyAt(snapshot, i - size);
                if (k !== kl || k !== ku) {
                    if (k && (kl || ku) && ((k !== kl && kl) || (k !== ku && ku))) {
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
    updateScaleLabel();
    mapCtx.fillStyle = '#0c0f14';
    mapCtx.fillRect(0, 0, vpW, vpH);
    mapCtx.imageSmoothingEnabled = false;

    const seed = document.getElementById('seed').value;
    const era = document.getElementById('era').value;
    const step = entryStepFromZoom();
    const civ = isCivilizationEnabled() ? 1 : 0;
    const prefix = `${seed}|${era}|${step}|${civ}|`;
    const showBiome = document.getElementById('showBiome').checked;
    const showRoads = document.getElementById('showRoads').checked;

    gridCtx.clearRect(0, 0, vpW, vpH);

    const entries = [];
    for (const [key, entry] of tileCache.entries()) {
        if (!entry.raw || !key.startsWith(prefix)) continue;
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

        if (!showBiome) {
            drawHeightmapOverlay(mapCtx, entry, x0, z0, tileW, tileH);
        }
        mapCtx.drawImage(tileImg, x0, z0, tileW, tileH);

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

const MIN_MINOR_GRID_PX = 16;
const MAJOR_GRID_RATIO = 16;

function resolveGridChunks() {
    const rawChunks = MIN_MINOR_GRID_PX / zoom;
    const exp = Math.max(0, Math.ceil(Math.log2(rawChunks)));
    const minorChunks = 2 ** exp;
    return {
        minorChunks,
        majorChunks: minorChunks * MAJOR_GRID_RATIO
    };
}

function updateScaleLabel() {
    const { minorChunks, majorChunks } = resolveGridChunks();
    document.getElementById('zoomLabel').textContent =
        `小格=${minorChunks} Chunk | 大格=${majorChunks} Chunk (${zoom.toFixed(2)}px/Chunk)`;
}

function drawGridLines(stepChunks, strokeStyle, lineWidth) {
    const minX = Math.floor((camX - vpW / (2 * zoom)) / stepChunks) * stepChunks;
    const maxX = Math.ceil((camX + vpW / (2 * zoom)) / stepChunks) * stepChunks;
    const minZ = Math.floor((camZ - vpH / (2 * zoom)) / stepChunks) * stepChunks;
    const maxZ = Math.ceil((camZ + vpH / (2 * zoom)) / stepChunks) * stepChunks;

    gridCtx.beginPath();
    gridCtx.strokeStyle = strokeStyle;
    gridCtx.lineWidth = lineWidth;
    for (let cx = minX; cx <= maxX; cx += stepChunks) {
        const sx = Math.round(vpW / 2 + (cx - camX) * zoom) + 0.5;
        gridCtx.moveTo(sx, 0);
        gridCtx.lineTo(sx, vpH);
    }
    for (let cz = minZ; cz <= maxZ; cz += stepChunks) {
        const sz = Math.round(vpH / 2 + (cz - camZ) * zoom) + 0.5;
        gridCtx.moveTo(0, sz);
        gridCtx.lineTo(vpW, sz);
    }
    gridCtx.stroke();
}

function drawGridOverlay() {
    const { minorChunks, majorChunks } = resolveGridChunks();
    if (minorChunks * zoom >= MIN_MINOR_GRID_PX) {
        drawGridLines(minorChunks, 'rgba(255, 255, 255, 0.12)', 1);
    }
    drawGridLines(majorChunks, 'rgba(255, 255, 255, 0.30)', 1);
}

function renderLegend() {
    if (!globalBiomesMeta) return;
    const box = document.getElementById('legend');
    box.innerHTML = '';
    for (const b of globalBiomesMeta) {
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
    zoom = clamp(zoom * (e.deltaY < 0 ? 1.2 : 1 / 1.2), MIN_ZOOM, MAX_ZOOM);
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
    const distText = formatGameLength(Math.hypot(cx, cz));
    const step = entryStepFromZoom();
    const spanChunks = TILE_SAMPLES * step;
    const tx = Math.floor(cx / spanChunks);
    const tz = Math.floor(cz / spanChunks);
    const civ = isCivilizationEnabled() ? 1 : 0;
    const entry = tileCache.get(`${document.getElementById('seed').value}|${document.getElementById('era').value}|${step}|${civ}|${tx}|${tz}`);
    if (!entry || !entry.raw) {
        hoverInfo.textContent = `Chunk (${cx}, ${cz}) | 距原点: ${distText}`;
        return;
    }
    const lx = clamp(Math.floor((cx - entry.raw.ox) / step), 0, entry.raw.size - 1);
    const lz = clamp(Math.floor((cz - entry.raw.oz) / step), 0, entry.raw.size - 1);
    const i = lz * entry.raw.size + lx;
    const h = Array.isArray(entry.raw.h) ? entry.raw.h[i] : '-';
    const biome = globalBiomesMeta?.[entry.raw.b[i]]?.name ?? '-';
    const cul = entry.raw.c[i] >= 0 ? `${entry.raw.cultures[entry.raw.c[i]].name} ${entry.raw.cultures[entry.raw.c[i]].ipa}` : '无主荒野';
    const pol = entry.raw.p[i] >= 0 ? entry.raw.polities[entry.raw.p[i]].name : '无主荒野';
    const site = entry.raw.s[i] > 0 ? SITE_INFO[entry.raw.s[i]].name : '无';
    hoverInfo.textContent = `Chunk (${cx}, ${cz}) | 距原点: ${distText} | 高度h: ${h} | 群系: ${biome} | 文化: ${cul} | 政体: ${pol} | 遗迹: ${site}`;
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
    cancelPendingFetches();
    metaSnapshot = null;
    tileCache.clear();
    centerOnSpawn();
}

toggleChronicleBtn.onclick = () => {
    const isOpen = chroniclePanel.classList.toggle('open');
    toggleChronicleBtn.classList.toggle('active', isOpen);
    if (isOpen) {
        loadWorldSummary();
    }
};


document.getElementById('resetView').onclick = () => {
    zoom = 3;
    centerOnSpawn();
};

let eraTimer = 0;
document.getElementById('era').oninput = () => {
    document.getElementById('eraVal').textContent = formatStepLabel(document.getElementById('era').value);
    scheduleDraw();
    clearTimeout(eraTimer);
    eraTimer = setTimeout(requestVisibleTiles, 120);
};
document.getElementById('seed').onchange = resetWorldData;
document.getElementById('showBiome').onchange = scheduleDraw;
document.getElementById('showSettlementRanges').onchange = onCivLayerChange;
document.getElementById('showCulture').onchange = onCivLayerChange;
document.getElementById('showRoads').onchange = onCivLayerChange;
document.getElementById('showSites').onchange = onCivLayerChange;
document.getElementById('showBorders').onchange = scheduleDraw;
document.getElementById('showGrid').onchange = scheduleDraw;
document.getElementById('rand').onclick = () => {
    document.getElementById('seed').value = Math.floor(Math.random() * 900000000) + 100000;
    resetWorldData();
};

window.addEventListener('resize', syncViewportSize);

ensureBiomesMetaLoaded();
syncViewportSize();
centerOnSpawn();
