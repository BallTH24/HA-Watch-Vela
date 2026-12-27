// Protocol constants, formatting helpers, and safe chunk reassembly for HA Watch S4.
// Exposed via app.ux (this.$app.$def.proto) so page .jsc bundles stay tiny.

export const PKG_NAME = 'com.novalab.hawatch'
export const STORAGE_KEY_STATE = 'ha.watch.state.v1'

export const CMD_TIMEOUT_MS = 4000
export const MAX_CHUNK_CHARS = 2400
export const CHUNK_TTL_MS = 12000

// Phase 2 reservation (CCTV / Hikvision / RTSP via HA camera_proxy; not wired in v1 UI)
export const CAM_PROTO = {
  REQ: 'ha_cam_req',
  CHUNK: 'ha_cam_chunk',
  MAX_DIM: 240,
  MAX_BYTES: 48 * 1024,
  CHUNK_CHARS: 2400
}

export const MSG_TYPE = {
  GET: 'ha_get',
  CALL: 'ha_call',
  STATE: 'ha_state',
  STATE_CHUNK: 'ha_state_chunk',
  ACK: 'ha_ack'
}

export function clamp(val, min, max) {
  const n = Number(val)
  if (isNaN(n)) return min
  if (n < min) return min
  if (n > max) return max
  return n
}

export function iconForKind(kind, entityId, name) {
  const k = String(kind || '').toLowerCase()
  const hint = (String(entityId || '') + ' ' + String(name || '')).toLowerCase()
  if (hint.indexOf('dehum') >= 0 || hint.indexOf('ลดความชื้น') >= 0) {
    return '/common/ic_dehumidifier.png'
  }
  if (hint.indexOf('purif') >= 0 || hint.indexOf('ฟอกอากาศ') >= 0) {
    return '/common/ic_purifier.png'
  }
  if (k === 'climate') return '/common/ic_climate.png'
  if (k === 'fan') return '/common/ic_fan.png'
  if (k === 'purifier') return '/common/ic_purifier.png'
  if (k === 'vacuum') return '/common/ic_vacuum.png'
  if (k === 'light') return '/common/ic_light.png'
  return '/common/ic_switch.png'
}

export function isToggleKind(kind) {
  return kind === 'light' || kind === 'switch'
}

export function hasDetailPage(kind) {
  return kind === 'climate' || kind === 'fan' || kind === 'purifier' || kind === 'vacuum'
}

export function pageForKind(kind) {
  if (kind === 'climate') return 'pages/climate'
  if (kind === 'fan') return 'pages/fan'
  if (kind === 'purifier') return 'pages/purifier'
  if (kind === 'vacuum') return 'pages/vacuum'
  return ''
}

export function isItemActive(item) {
  if (!item) return false
  const st = String(item.st || '').toLowerCase()
  return st !== '' && st !== 'off' && st !== 'unavailable' && st !== 'unknown' && st !== 'docked' && st !== 'idle' && st !== 'error'
}

export function progressClass(val, min, max) {
  const clamped = clamp(val, min, max)
  if (max <= min) return 'pb-0'
  const pct = ((clamped - min) / (max - min)) * 100
  if (pct <= 2) return 'pb-0'
  if (pct <= 15) return 'pb-10'
  if (pct <= 22) return 'pb-20'
  if (pct <= 29) return 'pb-25'
  if (pct <= 37) return 'pb-33'
  if (pct <= 45) return 'pb-40'
  if (pct <= 55) return 'pb-50'
  if (pct <= 63) return 'pb-60'
  if (pct <= 71) return 'pb-67'
  if (pct <= 77) return 'pb-75'
  if (pct <= 85) return 'pb-80'
  if (pct <= 94) return 'pb-90'
  return 'pb-100'
}

export function nextFanPercentage(currentPct, deltaDir, stepFromHa) {
  const cur = Math.round(clamp(currentPct, 0, 100))
  const haStep = Number(stepFromHa)
  const step = (!isNaN(haStep) && haStep > 1) ? haStep : 25
  const idx = Math.round(cur / step)
  const nextIdx = idx + (deltaDir > 0 ? 1 : -1)
  if (nextIdx <= 0) return 0
  const val = Math.round(nextIdx * step)
  return val >= 100 ? 100 : (val <= 0 ? 0 : val)
}

export function resolvePreset(presetModes, fallback, aliases) {
  if (Array.isArray(presetModes) && presetModes.length > 0 && Array.isArray(aliases)) {
    for (let i = 0; i < aliases.length; i++) {
      const a = String(aliases[i]).toLowerCase()
      for (let j = 0; j < presetModes.length; j++) {
        const m = String(presetModes[j])
        if (m.toLowerCase() === a) return m
      }
    }
    for (let i = 0; i < aliases.length; i++) {
      const a = String(aliases[i]).toLowerCase()
      for (let j = 0; j < presetModes.length; j++) {
        const m = String(presetModes[j])
        if (m.toLowerCase().indexOf(a) >= 0) return m
      }
    }
  }
  return fallback
}

export function pmQualityLabel(pm) {
  const v = Number(pm)
  if (isNaN(v) || v < 0) return { label: '--', cls: 'q-muted', sub: 'ไม่พบค่า PM2.5' }
  if (v <= 12) return { label: 'Excellent', cls: 'q-good', sub: 'อากาศดีเยี่ยม' }
  if (v <= 35) return { label: 'Good', cls: 'q-good', sub: 'อากาศดี' }
  if (v <= 55) return { label: 'Moderate', cls: 'q-warn', sub: 'ปานกลาง' }
  return { label: 'Poor', cls: 'q-bad', sub: 'คุณภาพอากาศต่ำ' }
}

export function formatClock(d) {
  const date = d || new Date()
  const h = String(date.getHours()).padStart(2, '0')
  const m = String(date.getMinutes()).padStart(2, '0')
  return h + ':' + m
}

export function formatAgo(tsSec) {
  if (!tsSec || tsSec <= 0) return 'ยังไม่เคยซิงก์'
  const diffSec = Math.max(0, Math.floor(Date.now() / 1000) - Math.floor(tsSec))
  if (diffSec < 10) return 'เมื่อสักครู่'
  if (diffSec < 60) return diffSec + ' วินาทีที่แล้ว'
  const diffMin = Math.floor(diffSec / 60)
  if (diffMin < 60) return diffMin + ' นาทีที่แล้ว'
  const diffHr = Math.floor(diffMin / 60)
  if (diffHr < 24) return diffHr + ' ชม. ที่แล้ว'
  const diffDay = Math.floor(diffHr / 24)
  return diffDay + ' วันที่แล้ว'
}

export function stateLabelThai(item) {
  if (!item) return '--'
  const st = String(item.st || '').toLowerCase()
  const k = item.k || ''
  if (st === 'unavailable') return 'ออฟไลน์'
  if (st === 'unknown' || st === '') return 'ไม่ทราบ'

  if (k === 'climate') {
    if (st === 'cool') return 'Cool'
    if (st === 'dry') return 'Dry'
    if (st === 'fan_only' || st === 'fan') return 'Fan'
    if (st === 'heat') return 'Heat'
    if (st === 'auto' || st === 'heat_cool') return 'Auto'
    if (st === 'off') return 'Off'
    return st
  }

  if (k === 'vacuum') {
    if (st === 'cleaning') return 'กำลังดูด'
    if (st === 'paused') return 'หยุดพัก'
    if (st === 'returning') return 'กำลังกลับแท่น'
    if (st === 'docked' || st === 'charging') return 'กำลังชาร์จ'
    if (st === 'idle') return 'พร้อมทำงาน'
    if (st === 'error') return 'ขัดข้อง'
    return st
  }

  if (st === 'on') return 'เปิด'
  if (st === 'off') return 'ปิด'
  return st
}

export function summaryValueText(item) {
  if (!item) return '--'
  const st = String(item.st || '').toLowerCase()
  const k = item.k || ''
  const label = stateLabelThai(item)
  if (st === 'unavailable' || st === 'unknown') return label

  if (k === 'climate') {
    if (st === 'off') return 'ปิด'
    if (item.v !== undefined && item.v !== null && item.v !== '') {
      return label + ' · ' + item.v + (item.u || '°C')
    }
    return label
  }

  if (k === 'purifier') {
    if (st === 'off') return 'ปิด'
    if (item.pm !== undefined && item.pm !== null && item.pm !== '') {
      return 'PM2.5 ' + item.pm
    }
    return item.md ? String(item.md) : 'เปิด'
  }

  if (k === 'fan') {
    if (st === 'off') return 'ปิด'
    if (item.v !== undefined && item.v !== null && item.v !== '') {
      return item.v + (item.u || '%')
    }
    return 'เปิด'
  }

  if (k === 'vacuum') {
    if (item.v !== undefined && item.v !== null && item.v !== '') {
      return label + ' · ' + item.v + (item.u || '%')
    }
    return label
  }

  return label
}

export function safeJsonParse(raw) {
  if (!raw) return null
  if (typeof raw === 'object') return raw
  try {
    return JSON.parse(String(raw))
  } catch (e) {
    return null
  }
}

export function createChunkBuffer() {
  return { id: '', total: 0, parts: [], received: 0, updatedAt: 0 }
}

export function feedChunk(buf, msg) {
  const cid = String(msg.cid || '')
  const i = Number(msg.i)
  const n = Number(msg.n)
  const data = typeof msg.data === 'string' ? msg.data : ''
  if (!cid || isNaN(i) || isNaN(n) || n < 1 || n > 64 || i < 0 || i >= n) {
    return null
  }
  const now = Date.now()
  if (buf.id !== cid || buf.total !== n || (now - buf.updatedAt > CHUNK_TTL_MS)) {
    buf.id = cid
    buf.total = n
    buf.parts = []
    buf.received = 0
  }
  buf.updatedAt = now
  if (buf.parts[i] === undefined) {
    buf.received += 1
  }
  buf.parts[i] = data
  if (buf.received >= buf.total) {
    const joined = buf.parts.join('')
    buf.id = ''
    buf.total = 0
    buf.parts = []
    buf.received = 0
    return joined
  }
  return null
}

export function sanitizeObject(obj) {
  if (!obj || typeof obj !== 'object') return null
  const out = {}
  const keys = Object.keys(obj)
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i]
    const v = obj[k]
    if (v === undefined || v === null || typeof v === 'function') continue
    if (typeof v === 'number') {
      if (isNaN(v) || !isFinite(v)) continue
      out[k] = v
    } else if (typeof v === 'string' || typeof v === 'boolean') {
      out[k] = v
    } else if (typeof v === 'object' && !Array.isArray(v)) {
      const nested = sanitizeObject(v)
      if (nested && Object.keys(nested).length > 0) out[k] = nested
    }
  }
  return out
}

export function formatErr(err, code, apiName) {
  let raw = ''
  let c = typeof code === 'number' ? code : -1
  if (err === null || err === undefined || err === '') {
    raw = ''
  } else if (typeof err === 'string' || typeof err === 'number' || typeof err === 'boolean') {
    raw = String(err)
  } else if (typeof err === 'object') {
    if (c < 0 && typeof err.code === 'number') c = err.code
    if (c < 0 && typeof err.errCode === 'number') c = err.errCode
    const cand = err.errMsg || err.message || err.data || ''
    if (typeof cand === 'string' || typeof cand === 'number') {
      raw = String(cand)
    } else if (cand && typeof cand === 'object') {
      try {
        raw = JSON.stringify(cand)
      } catch (e) {
        raw = ''
      }
    }
    if (!raw) {
      try {
        const s = JSON.stringify(err)
        if (s && s !== '{}') raw = s
      } catch (e) {
        raw = ''
      }
    }
  }
  if (raw === '[object Object]') raw = ''
  const msg = raw || errHintThai(c, '')
  let line = c >= 0 ? (c + ': ' + msg) : msg
  if (apiName) line = apiName + ' -> ' + line
  if (line.length > 76) line = line.slice(0, 73) + '...'
  return line
}

export function errHintThai(code, err) {
  if (err) {
    const s = typeof err === 'string' ? err : formatErr(err, code)
    if (s.indexOf('timeout') >= 0) return 'หมดเวลา 4 วิ (ตรวจ HA / Tailscale)'
    if (s.indexOf('not_allowed') >= 0) return 'entity/service ไม่อยู่ใน allowlist'
    if (s.indexOf('no_token') >= 0 || s.indexOf('no_config') >= 0) return 'ยังไม่ตั้งค่า HA บนมือถือ'
    return s
  }
  if (code === 0) return 'ปกติ'
  if (code === 204) return 'ไม่พบแอปมือถือหรือยังไม่เชื่อมต่อ'
  if (code === 1000) return 'ระบบไม่รองรับการเชื่อมต่อ'
  if (code === 1001) return 'ยังไม่ได้เชื่อมบลูทูธกับมือถือ'
  if (code === 1006) return 'ไม่ได้เชื่อมต่อมือถือ / Mi Fitness'
  if (code === 202) return 'ข้อมูลส่งไม่ถูกต้อง (invalid data)'
  return code < 0 ? 'ยังไม่พร้อม' : 'รหัสข้อผิดพลาด ' + code
}
