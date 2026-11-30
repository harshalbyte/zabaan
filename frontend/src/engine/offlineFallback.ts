export type Role = 'trader' | 'tech' | 'contractor'
export type Status = 'DRAFT' | 'CONFIRMED PAKKA' | 'SAARTHI FLAGGED'

export interface Entry {
  id: string | number
  party: string
  item: string
  qty: string
  rate: number
  total: number
  jama: number
  udhaar: number
  days?: number
  kg?: number
  status: Status
  warn?: string
  note?: string
  parchiText?: string
}

export interface Msg {
  from: 'user' | 'saarthi'
  text: string
}

export interface Res {
  entries: Entry[]
  reply: string
  parchi?: Entry
}

export const credit: Record<string, { due: number; days: number }> = { ramesh: { due: 18000, days: 40 } }
const COST = 25

export const seed: Record<Role, Entry[]> = {
  trader: [{ id: 1, party: 'Sita Devi', item: 'Aloo', qty: '60 kg', rate: 18, total: 1080, jama: 1080, udhaar: 0, status: 'CONFIRMED PAKKA' }],
  tech: [{ id: 1, party: 'Gupta ji', item: 'Geyser — no heating', qty: '1 job', rate: 0, total: 850, jama: 850, udhaar: 0, status: 'CONFIRMED PAKKA' }],
  contractor: [{ id: 1, party: 'Sharma Flat', item: 'Haazri 1 mistri · 2 helper', qty: '3 labour', rate: 0, total: 2100, jama: 2100, udhaar: 0, status: 'CONFIRMED PAKKA' }],
}

let uid = 100
const n = (t: string, r: RegExp) => {
  const m = t.match(r)
  return m ? +m[1] : undefined
}
const cap = (s: string) => (s ? s[0].toUpperCase() + s.slice(1) : 'Party')
const ECODES: Record<string, [string, number]> = {
  e1: ['Indoor temp sensor fault', 450],
  e3: ['Gas leak / low pressure', 2200],
  e4: ['Outdoor compressor / IPM board fault', 3200],
  e5: ['Overcurrent protection', 1800],
}

function traderCheck(e: Entry, saarthi: boolean): Entry {
  const w: string[] = []
  if (e.rate && e.rate < COST) w.push(`Bhaav ₹${e.rate}/kg cost ₹${COST}/kg se neeche hai.`)
  const c = credit[e.party.toLowerCase()]
  if (c && c.days >= 40 && e.udhaar > 0) w.push(`${e.party} ka ₹${c.due.toLocaleString('en-IN')} ${c.days} din se baaki hai.`)
  return w.length && saarthi ? { ...e, status: 'SAARTHI FLAGGED', warn: w.join(' ') } : { ...e, status: 'DRAFT', warn: undefined }
}

function ask(role: Role, t: string, es: Entry[]): string {
  if (/ramesh/.test(t)) {
    const d = es.filter(e => e.party.toLowerCase().includes('ramesh')).reduce((s, e) => s + e.udhaar, 0) + credit.ramesh.due
    return `Ramesh ka total ₹${d.toLocaleString('en-IN')} baaki hai, 40 din purana. Naya udhaar mat dijiye.`
  }
  if (/putty|coat/.test(t)) return '2 coats putty ke liye lagbhag 1 bag (20 kg) har 180 sq ft. 12 by 14 room ke liye 3 bag lagenge.'
  if (/e\d/.test(t)) {
    const k = t.match(/e\d/)![0]
    const x = ECODES[k]
    if (x) return `${k.toUpperCase()}: ${x[0]}. Part lagbhag ₹${x[1].toLocaleString('en-IN')} ka aata hai.`
  }
  return role === 'trader'
    ? 'Boliye, kaunsa maal, kitna, kis bhaav pe?'
    : role === 'tech'
      ? 'Error code ya multimeter reading boliye.'
      : 'Haazri ya material boliye.'
}

export function run(role: Role, text: string, es: Entry[], saarthi = true): Res {
  const t = text.toLowerCase()
  const cur = [...es].reverse().find(e => e.status !== 'CONFIRMED PAKKA')
  const put = (e: Entry) => (es.some(x => x.id === e.id) ? es.map(x => (x.id === e.id ? e : x)) : [...es, e])

  if (/pakka|done/.test(t)) {
    if (!cur) return { entries: es, reply: 'Koi draft nahi hai.' }
    const e: Entry = { ...cur, status: 'CONFIRMED PAKKA', warn: undefined }
    return { entries: put(e), reply: 'Pakka kar diya. WhatsApp parchi tayyar hai.', parchi: e }
  }
  if (/\?|kitna|kitne|kitni/.test(t) && !/ke room/.test(t)) return { entries: es, reply: ask(role, t, es) }

  if (role === 'trader') {
    const rate = n(t, /(\d+)\s*rup/)
    const kg = n(t, /(\d+)\s*kilo/)
    const cr = n(t, /(\d+)\s*crate/)
    const jama = n(t, /(\d+)\s*jama/)
    const days = n(t, /(\d+)\s*din/)
    const nums = t.match(/\d+/g)
    if (/nahi/.test(t) && cur && nums) {
      const r = +nums[nums.length - 1]
      const e = traderCheck({ ...cur, rate: r, total: (cur.kg || 0) * r, udhaar: (cur.kg || 0) * r - cur.jama }, saarthi)
      return { entries: put(e), reply: `Theek hai, bhaav ₹${r} kar diya. Total ₹${e.total}.${e.warn ? ' Warning abhi bhi hai.' : ''}` }
    }
    if (kg || cr) {
      const mParty = t.match(/^([a-z]+)/)
      const party = cap(mParty ? mParty[1] : 'Party')
      const r = rate || 0
      const qtyNum = kg || (cr ? cr * 20 : 0)
      const tot = qtyNum * r
      const e = traderCheck(
        {
          id: uid++,
          party,
          item: /tamatar/.test(t) ? 'Tamatar' : /aloo/.test(t) ? 'Aloo' : 'Maal',
          qty: `${cr ? cr + ' crate · ' : ''}${kg ? kg + ' kg' : ''}`.trim(),
          kg: qtyNum,
          rate: r,
          total: tot,
          jama: jama || 0,
          udhaar: Math.max(0, tot - (jama || 0)),
          status: 'DRAFT',
        },
        saarthi,
      )
      return {
        entries: put(e),
        reply: e.warn ? `Ruko! ${e.warn}` : `${party} ka ${e.qty} ${e.item}, ₹${r}. Jama ₹${jama || 0}, baaki ₹${e.udhaar} udhaar. Draft ready.`,
      }
    }
    if (cur && (rate || days)) {
      const r = rate ?? cur.rate
      const tot = (cur.kg || 0) * r
      const e = traderCheck({ ...cur, rate: r, total: tot, udhaar: Math.max(0, tot - cur.jama), days: days ?? cur.days, jama: cur.jama }, saarthi)
      return { entries: put(e), reply: e.warn ? `Saavdhan! ${e.warn} Reject karein ya pakka?` : `Bhaav ₹${r} update.` }
    }
  }

  if (role === 'tech') {
    const code = t.match(/\be(\d)\b/)
    if (code && ECODES['e' + code[1]]) {
      const [d, c] = ECODES['e' + code[1]]
      const e: Entry = {
        id: uid++,
        party: 'AC Job #' + (es.length + 1),
        item: `E${code[1]} — ${d}`,
        qty: '1 job',
        rate: 0,
        total: c,
        jama: 0,
        udhaar: c,
        status: 'DRAFT',
        note: 'Outdoor unit 10s mein band: compressor/IPM check',
      }
      return { entries: put(e), reply: `E${code[1]}: ${d}. Estimated part ₹${c.toLocaleString('en-IN')}. Ab multimeter se compressor winding check karein.` }
    }
    const ohm = n(t, /(\d+(?:\.\d+)?)\s*ohm/)
    if (cur && ohm !== undefined) {
      const ok = ohm >= 10 && ohm <= 20
      const e: Entry = { ...cur, note: `Reading ${ohm}Ω — ${ok ? 'winding theek' : 'range ke bahar'}` }
      return {
        entries: put(e),
        reply: ok
          ? `${ohm} ohm theek range (10–20Ω) mein hai. Compressor winding sahi, IPM board suspect karein.`
          : `${ohm} ohm range ke bahar hai. Winding badalni pad sakti hai.`,
      }
    }
  }

  if (role === 'contractor') {
    const m = n(t, /(\d+)\s*mistri/)
    const h = n(t, /(\d+)\s*helper/)
    if (m !== undefined || h !== undefined) {
      const tot = (m || 0) * 900 + (h || 0) * 600
      const e: Entry = {
        id: uid++,
        party: 'Sharma Flat',
        item: `Haazri ${m || 0} mistri · ${h || 0} helper`,
        qty: `${(m || 0) + (h || 0)} labour`,
        rate: 0,
        total: tot,
        jama: 0,
        udhaar: tot,
        status: 'DRAFT',
      }
      return { entries: put(e), reply: `Haazri lag gayi. Aaj ki mazdoori ₹${tot.toLocaleString('en-IN')}.` }
    }
    const dim = t.match(/(\d+)\s*by\s*(\d+)/)
    const bags = n(t, /(\d+)\s*bag/)
    if (dim && bags) {
      const area = 2 * (+dim[1] + +dim[2]) * 10
      const need = Math.ceil(area / 180)
      let e: Entry = {
        id: uid++,
        party: 'Sharma Flat',
        item: `Putty ${dim[1]}×${dim[2]} room`,
        qty: `${bags} bag`,
        rate: 850,
        total: bags * 850,
        jama: 0,
        udhaar: bags * 850,
        status: 'DRAFT',
      }
      if (bags < need && saarthi) {
        e = { ...e, status: 'SAARTHI FLAGGED', warn: `Deewar ~${area} sq ft, 2 coat ke liye ${need} bag chahiye. ${bags} kam padenge.` }
      }
      return { entries: put(e), reply: e.warn ? `Ruko! ${e.warn}` : 'Material theek hai.' }
    }
  }

  return { entries: es, reply: ask(role, t, es) }
}
