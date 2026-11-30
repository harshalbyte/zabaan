import { Component, ErrorInfo, ReactNode, useEffect, useRef, useState } from 'react'
import { motion, AnimatePresence, useScroll, useTransform } from 'framer-motion'
import { Mic, MessageCircle, X, Send, AudioLines, ShieldAlert, Store, Wrench, HardHat, ArrowRight, FileText } from 'lucide-react'
import { api, isStandalone, BackendLedgerEntry } from './api/zabaanApi'
import { run, seed, credit, Role, Entry, Msg, Res, Status } from './engine/offlineFallback'

const sp = { type: 'spring', stiffness: 320, damping: 28 } as const
const T = {
  trader: { n: 'Mandi Trader', c: '#D97757', bg: '#DCE7DF', Icon: Store, d: 'Crate/weight ledger, udhaar credit shield, instant WhatsApp parchi.' },
  tech: { n: 'Field Technician', c: '#4A7C7E', bg: '#DDE8EC', Icon: Wrench, d: 'Hands-free multimeter diagnostics, AC error codes, spare-part pricing.' },
  contractor: { n: 'Site Contractor', c: '#C88A3B', bg: '#F2E8D5', Icon: HardHat, d: 'Room-wise material estimator, mistri/helper attendance, scope-change lock.' },
}
const PRESETS: Record<Role, string[]> = {
  trader: [
    'Ramesh bhai, 4 crate tamatar, 92 kilo, 28 rupaye bhaav, 500 jama, baaki udhaar',
    'Bhaiya 24 rupaye laga do, payment 20 din baad',
    'Nahi nahi, 28 nahi 26 rupaye karo',
    'Done, pakka',
  ],
  tech: [
    'Inverter AC mein E4 error blink ho raha hai, outdoor unit 10 second mein band',
    'Multimeter pe 14.2 ohms aa raha hai',
    'Done, pakka',
  ],
  contractor: [
    'Aaj 2 mistri 1 helper ki haazri laga do',
    '12 by 14 ke room ke liye 2 bag putty mangwa lo',
    'Done, pakka',
  ],
}
const inr = (v: number) => '₹' + Number(v || 0).toLocaleString('en-IN')

function mapBackendStatus(s: BackendLedgerEntry['status']): Status {
  if (s === 'CONFIRMED_PAKKA') return 'CONFIRMED PAKKA'
  if (s === 'SAARTHI_FLAGGED') return 'SAARTHI FLAGGED'
  return 'DRAFT'
}

function mapBackendEntry(b: BackendLedgerEntry): Entry {
  return {
    id: b.id,
    party: b.partyName,
    item: b.itemName,
    qty: `${b.quantity} ${b.unit}`,
    rate: Number(b.unitRate || 0),
    total: Number(b.totalAmount || 0),
    jama: Number(b.paidAmount || 0),
    udhaar: Number(b.udhaarAmount || 0),
    status: mapBackendStatus(b.status),
    warn: b.saarthiWarning || undefined,
    note: b.rawUtterance || undefined,
    parchiText: b.whatsappParchiText || undefined,
  }
}

function useMic(onFinal: (t: string) => void) {
  const [listening, setL] = useState(false)
  const [interim, setI] = useState('')
  const rec = useRef<any>(null)
  const cb = useRef(onFinal)
  cb.current = onFinal

  useEffect(() => {
    return () => {
      try {
        rec.current?.stop()
      } catch {
        // ignore cleanup errors
      }
    }
  }, [])

  const toggle = () => {
    if (listening) {
      try {
        rec.current?.stop()
      } catch {
        setL(false)
        setI('')
      }
      return
    }
    const SR = (window as any).SpeechRecognition || (window as any).webkitSpeechRecognition
    if (!SR) {
      alert('Is browser mein mic support nahi hai. "Simulate Voice" use karein.')
      return
    }
    try {
      const r = new SR()
      r.lang = 'en-IN'
      r.interimResults = true
      r.continuous = false
      r.onresult = (e: any) => {
        let s = ''
        let f = ''
        const results = e?.results
        if (results) {
          for (let i = 0; i < results.length; i++) {
            const res = results[i]
            const transcript = res?.[0]?.transcript || ''
            if (res?.isFinal) f += transcript
            else s += transcript
          }
        }
        setI(s || f)
        if (f) {
          cb.current(f)
          setI('')
        }
      }
      r.onend = () => {
        setL(false)
        setI('')
      }
      r.onerror = () => {
        setL(false)
        setI('')
      }
      rec.current = r
      r.start()
      setL(true)
    } catch {
      setL(false)
      setI('')
    }
  }
  return { listening, interim, toggle }
}

const speak = (t: string) => {
  try {
    if (!('speechSynthesis' in window)) return
    speechSynthesis.cancel()
    const u = new SpeechSynthesisUtterance(t)
    u.lang = 'en-IN'
    u.rate = 0.95
    speechSynthesis.speak(u)
  } catch {
    // ignore TTS errors
  }
}

class ErrorBoundary extends Component<{ children: ReactNode }, { error: Error | null }> {
  state: { error: Error | null } = { error: null }
  static getDerivedStateFromError(error: Error) {
    return { error }
  }
  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error('Zabaan UI error:', error, info)
  }
  render() {
    if (this.state.error) {
      return (
        <div className="min-h-screen grid place-items-center p-6 bg-[#F7F5F0] text-[#2a2f27]">
          <div className="glass rounded-[28px] p-6 max-w-md text-center space-y-3">
            <p className="font-extrabold text-lg text-[#B8452F]">Kuch gadbad ho gayi</p>
            <p className="text-sm text-stone-600">{this.state.error.message}</p>
            <button
              onClick={() => this.setState({ error: null })}
              className="rounded-full bg-[#3B8C6E] text-white text-sm font-bold px-5 py-2"
            >
              Dobara Shuru Karein
            </button>
          </div>
        </div>
      )
    }
    return this.props.children
  }
}

const Eq = ({ on, color = '#3B8C6E' }: { on: boolean; color?: string }) => (
  <div className="flex items-end gap-[3px] h-6">
    {[0, 1, 2, 3, 4].map(i => (
      <span
        key={i}
        className={`w-[3px] rounded-full transition-all duration-200 ${on ? 'eq-bar' : ''}`}
        style={{ background: color, height: on ? undefined : 6, animationDelay: on ? `${i * 0.1}s` : undefined }}
      />
    ))}
  </div>
)

function Mesh() {
  return (
    <div className="fixed inset-0 -z-10 overflow-hidden">
      {[
        ['#EAE4D7', '-10%', '-10%'],
        ['#E3ECE6', '60%', '10%'],
        ['#F3E5DC', '20%', '60%'],
      ].map(([c, l, t], i) => (
        <motion.div
          key={i}
          className="absolute w-[520px] h-[520px] rounded-full blur-3xl opacity-80"
          style={{ background: c, left: l, top: t }}
          animate={{ x: [0, 60, -40, 0], y: [0, -40, 50, 0] }}
          transition={{ repeat: Infinity, duration: 26 + i * 6, ease: 'easeInOut' }}
        />
      ))}
    </div>
  )
}

function Landing({ pick, mic, sa }: { pick: (r: Role) => void; mic: ReturnType<typeof useMic>; sa: boolean }) {
  const { scrollY } = useScroll()
  const y1 = useTransform(scrollY, [0, 500], [0, -120])
  const y2 = useTransform(scrollY, [0, 500], [0, -60])
  const y3 = useTransform(scrollY, [0, 500], [0, -180])
  return (
    <div>
      <nav className="fixed top-4 left-1/2 -translate-x-1/2 z-40 glass rounded-full px-5 py-2.5 flex items-center gap-5">
        <span className="font-extrabold flex items-center gap-1.5">
          <AudioLines size={18} className="text-[#3B8C6E]" />
          Zabaan
        </span>
        <a href="#roles" className="text-sm rounded-full bg-[#DCE7DF] px-3 py-1 font-semibold">
          Jump to Demo
        </a>
        <span className="flex items-center gap-1.5 text-xs text-stone-500">
          <i className={`w-2 h-2 rounded-full ${sa ? 'bg-amber-500' : 'bg-emerald-500'}`} />
          {sa ? 'Standalone' : 'Backend live'}
        </span>
      </nav>
      <section className="min-h-screen relative flex flex-col items-center justify-center text-center px-6">
        <motion.h1
          initial={{ opacity: 0, y: 24 }}
          animate={{ opacity: 1, y: 0 }}
          transition={sp}
          className="text-5xl md:text-7xl font-extrabold tracking-tight max-w-3xl leading-[1.05]"
        >
          India’s Commerce Runs on <span className="text-[#D97757]">Zabaan.</span>
        </motion.h1>
        <p className="mt-5 text-stone-600 max-w-md">
          Bolo. Zabaan likh deta hai — ledger, diagnosis, hisaab. Saarthi dekhta hai ki aap kabhi ghaate mein na jaayein.
        </p>
        <button
          onClick={mic.toggle}
          className="glass mt-8 rounded-full px-6 py-3 flex items-center gap-3 font-semibold active:scale-95 transition"
        >
          <Eq on={mic.listening} />
          {mic.listening ? mic.interim || 'Sun raha hoon…' : 'Boliye: “Main trader hoon”'}
        </button>
        <motion.div
          style={{ y: y1 }}
          className="glass absolute left-[6%] top-[28%] rounded-[28px] p-4 w-56 text-left hidden md:block rotate-[-4deg]"
        >
          <p className="text-[10px] font-bold text-emerald-700 mb-1">WHATSAPP PARCHI</p>
          <p className="num text-xs">
            Ramesh · Tamatar
            <br />
            92 kg × ₹28 = ₹2,576
          </p>
        </motion.div>
        <motion.div
          style={{ y: y2 }}
          className="absolute right-[8%] top-[34%] rounded-full px-4 py-2 text-white text-sm font-semibold bg-[#E06D53] hidden md:block rotate-3"
        >
          ⚠ Bhaav cost se neeche hai
        </motion.div>
        <motion.div style={{ y: y3 }} className="glass absolute right-[16%] bottom-[14%] rounded-full px-5 py-3 hidden md:block">
          <Eq on />
        </motion.div>
      </section>
      <section id="roles" className="min-h-screen px-6 py-24 max-w-6xl mx-auto">
        <h2 className="text-3xl font-extrabold text-center mb-12">Aap kaun hain?</h2>
        <div className="grid md:grid-cols-3 gap-6">
          {(Object.keys(T) as Role[]).map((r, i) => {
            const t = T[r]
            return (
              <motion.button
                key={r}
                onClick={() => pick(r)}
                initial={{ opacity: 0, y: 40 }}
                whileInView={{ opacity: 1, y: 0 }}
                viewport={{ once: true }}
                transition={{ ...sp, delay: i * 0.08 }}
                whileHover={{ rotate: i % 2 ? 1.5 : -1.5, y: -8 }}
                className="glass rounded-[28px] p-8 text-left min-h-[320px] flex flex-col"
                style={{ background: t.bg + 'cc' }}
              >
                <span className="w-14 h-14 rounded-full grid place-items-center text-white" style={{ background: t.c }}>
                  <t.Icon />
                </span>
                <h3 className="text-2xl font-extrabold mt-6">{t.n}</h3>
                <p className="mt-2 text-stone-600 flex-1">{t.d}</p>
                <span className="flex items-center gap-1 font-semibold" style={{ color: t.c }}>
                  Shuru karein <ArrowRight size={16} />
                </span>
              </motion.button>
            )
          })}
        </div>
      </section>
    </div>
  )
}

function Feed({ msgs }: { msgs: Msg[] }) {
  const end = useRef<HTMLDivElement>(null)
  useEffect(() => {
    end.current?.scrollIntoView({ behavior: 'smooth' })
  }, [msgs])
  return (
    <div className="space-y-2 overflow-y-auto flex-1 pr-1">
      {msgs.map((m, i) => (
        <motion.div
          key={i}
          initial={{ opacity: 0, y: 12 }}
          animate={{ opacity: 1, y: 0 }}
          transition={sp}
          className={`max-w-[85%] rounded-[20px] px-4 py-2 text-sm ${m.from === 'user' ? 'ml-auto bg-white/90' : 'bg-[#3B8C6E]/15 text-emerald-950'}`}
        >
          {m.text}
        </motion.div>
      ))}
      <div ref={end} />
    </div>
  )
}

export default function App() {
  return (
    <ErrorBoundary>
      <ZabaanApp />
    </ErrorBoundary>
  )
}

function ZabaanApp() {
  const [role, setRole] = useState<Role | null>(null)
  const [data, setData] = useState(seed)
  const [saarthi, setSaarthi] = useState(true)
  const [msgs, setMsgs] = useState<Msg[]>([{ from: 'saarthi', text: 'Namaste! Main Saarthi hoon. Boliye ya neeche se preset chuniye.' }])
  const [parchi, setParchi] = useState<Entry | null>(null)
  const [drawer, setDrawer] = useState(false)
  const [sa, setSa] = useState(false)
  const [txt, setTxt] = useState('')
  const merchantIds = useRef<Partial<Record<Role, string>>>({})

  // Initial health check so landing badge reflects backend availability
  useEffect(() => {
    api.health().then(() => setSa(isStandalone()))
  }, [])

  // Authenticate & sync seeded workspace when a role is selected
  useEffect(() => {
    if (!role) return
    let cancelled = false
    ;(async () => {
      const auth = await api.login(role)
      if (cancelled) return
      setSa(isStandalone())
      if (auth?.user?.id) {
        merchantIds.current[role] = auth.user.id
        setSaarthi(auth.user.saarthiEnabled)
        const summary = await api.summary(auth.user.id)
        if (!cancelled && summary?.recentEntries?.length) {
          setData(d => ({ ...d, [role]: summary.recentEntries.map(mapBackendEntry).reverse() }))
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [role])

  const pickVoice = (t: string) => {
    t = t.toLowerCase()
    const r: Role | null = /trader|mandi/.test(t) ? 'trader' : /tech/.test(t) ? 'tech' : /contractor|site/.test(t) ? 'contractor' : null
    if (r) setRole(r)
  }

  const handle = async (text: string, rl = role) => {
    if (!rl) return
    setMsgs(m => [...m, { from: 'user', text }])
    const es = data[rl]
    const merchantId = merchantIds.current[rl]
    const activeDraft = [...es].reverse().find(e => e.status !== 'CONFIRMED PAKKA')
    const activeEntryId = typeof activeDraft?.id === 'string' ? activeDraft.id : null

    if (merchantId) {
      const remote = await api.voice({
        merchantId,
        transcript: text,
        confidence: 0.95,
        activeEntryId,
      })
      setSa(isStandalone())
      if (remote && !isStandalone()) {
        const reply =
          remote.saarthiAlert?.spokenReplyHinglish ||
          remote.saarthiAlert?.headline ||
          'Ho gaya.'
        if (remote.updatedEntry) {
          const mapped = mapBackendEntry(remote.updatedEntry)
          if (remote.whatsappParchi) mapped.parchiText = remote.whatsappParchi
          setData(d => ({
            ...d,
            [rl]: d[rl].some(x => x.id === mapped.id)
              ? d[rl].map(x => (x.id === mapped.id ? mapped : x))
              : [...d[rl], mapped],
          }))
          if (remote.whatsappParchi) setParchi(mapped)
        }
        setMsgs(m => [...m, { from: 'saarthi', text: reply }])
        speak(reply)
        return
      }
    }

    const r: Res = run(rl, text, es, saarthi)
    setData(d => ({ ...d, [rl]: r.entries }))
    setMsgs(m => [...m, { from: 'saarthi', text: r.reply }])
    speak(r.reply)
    if (r.parchi) setParchi(r.parchi)
  }

  const mic = useMic(t => (role ? handle(t) : pickVoice(t)))

  const toggleSaarthi = () => {
    const next = !saarthi
    setSaarthi(next)
    const id = role ? merchantIds.current[role] : undefined
    if (id) api.setSaarthi(id, next)
  }

  if (!role)
    return (
      <>
        <Mesh />
        <div className="grain" />
        <Landing pick={setRole} mic={mic} sa={sa} />
      </>
    )

  const t = T[role]
  const es = data[role]
  const conf = es.filter(e => e.status === 'CONFIRMED PAKKA')
  const sum = (a: Entry[], k: 'total' | 'udhaar') => a.reduce((s, e) => s + e[k], 0)
  const kpis =
    role === 'trader'
      ? [
          ['Today’s Sales', inr(48250 + sum(conf.slice(1), 'total'))],
          ['Pending Udhaar', inr(credit.ramesh.due + sum(es, 'udhaar'))],
          ['Deals Locked', String(11 + conf.length)],
        ]
      : role === 'tech'
        ? [
            ['Active Jobs', String(3 + es.length)],
            ['Diagnosed Today', String(5 + es.length)],
            ['Est. Parts Value', inr(6400 + sum(es.slice(1), 'total'))],
          ]
        : [
            ['Site Spend', inr(34800 + sum(es.slice(1), 'total'))],
            ['Active Labour', '5 Mistri · 3 Helper'],
            ['Material Alerts', String(es.filter(e => e.status === 'SAARTHI FLAGGED').length)],
          ]

  const lock = async (e: Entry) => {
    if (typeof e.id === 'string') {
      const res = await api.lockEntry(e.id)
      if (res?.entry) {
        const mapped = mapBackendEntry(res.entry)
        mapped.parchiText = res.whatsappParchiText
        setData(d => ({ ...d, [role]: d[role].map(x => (x.id === e.id ? mapped : x)) }))
        setParchi(mapped)
        return
      }
    }
    setData(d => ({ ...d, [role]: d[role].map(x => (x.id === e.id ? { ...x, status: 'CONFIRMED PAKKA', warn: undefined } : x)) }))
    setParchi({ ...e, status: 'CONFIRMED PAKKA' })
  }

  const reject = (e: Entry) => {
    setData(d => ({ ...d, [role]: d[role].filter(x => x.id !== e.id) }))
    setMsgs(m => [...m, { from: 'saarthi', text: 'Deal reject kar di.' }])
  }

  const pill = {
    DRAFT: 'bg-stone-200 text-stone-700',
    'CONFIRMED PAKKA': 'bg-[#DCE7DF] text-emerald-800',
    'SAARTHI FLAGGED': 'bg-[#E06D53] text-white',
  }

  return (
    <>
      <Mesh />
      <div className="grain" />
      <div className="max-w-6xl mx-auto px-4 pt-4 pb-72 relative">
        <motion.div
          animate={{ opacity: saarthi ? [0.35, 0.8, 0.35] : 0, scale: saarthi ? [1, 1.03, 1] : 1 }}
          transition={{ repeat: Infinity, duration: 4 }}
          className="absolute inset-x-0 top-0 h-40 rounded-[40px] bg-[#3B8C6E]/25 blur-3xl -z-0 pointer-events-none"
        />
        <div className="glass rounded-full p-2 flex flex-wrap items-center gap-2 relative z-10">
          <div className="flex gap-1 flex-1 min-w-0">
            {(Object.keys(T) as Role[]).map(r => (
              <button key={r} onClick={() => setRole(r)} className="relative rounded-full px-4 py-2 text-sm font-semibold">
                {r === role && <motion.span layoutId="rolepill" transition={sp} className="absolute inset-0 rounded-full" style={{ background: T[r].bg }} />}
                <span className="relative flex items-center gap-1.5">{T[r].n}</span>
              </button>
            ))}
          </div>
          <button
            onClick={toggleSaarthi}
            className={`rounded-full p-1 pr-4 flex items-center gap-2 text-sm font-bold transition-colors ${saarthi ? 'bg-[#3B8C6E] text-white' : 'bg-stone-200'}`}
          >
            <motion.span layout transition={sp} className={`w-7 h-7 rounded-full bg-white ${saarthi ? 'order-2' : 'order-1'}`} />
            <span className="order-1">Saarthi AI: {saarthi ? 'ON' : 'OFF'}</span>
          </button>
          <button onClick={() => setDrawer(true)} className="rounded-full bg-white/80 p-2.5">
            <MessageCircle size={18} />
          </button>
        </div>
        <div className="grid grid-cols-1 md:grid-cols-3 gap-3 mt-4 relative z-10">
          {kpis.map(([l, v]) => (
            <motion.div key={l} layout className="glass rounded-full px-6 py-3">
              <p className="text-xs text-stone-500">{l}</p>
              <p className="num font-bold text-lg" style={{ color: t.c }}>
                {v}
              </p>
            </motion.div>
          ))}
        </div>
        <div className="grid md:grid-cols-[1.6fr_1fr] gap-4 mt-4 relative z-10">
          <div className="space-y-3">
            <AnimatePresence initial={false}>
              {[...es].reverse().map(e => (
                <motion.div
                  key={e.id}
                  layout
                  initial={{ opacity: 0, y: 16 }}
                  animate={{ opacity: 1, y: 0 }}
                  exit={{ opacity: 0, scale: 0.95 }}
                  transition={sp}
                  className="glass rounded-[28px] p-5"
                >
                  <div className="flex justify-between items-start gap-2">
                    <div>
                      <p className="font-extrabold">{e.party}</p>
                      <p className="text-sm text-stone-600">{e.item}</p>
                    </div>
                    <span className={`text-[10px] font-bold rounded-full px-3 py-1 ${pill[e.status]}`}>{e.status}</span>
                  </div>
                  <div className="num text-sm mt-3 flex flex-wrap gap-x-5 gap-y-1">
                    <span>{e.qty}</span>
                    {e.rate > 0 && <span>@ {inr(e.rate)}</span>}
                    <b>{inr(e.total)}</b>
                  </div>
                  {e.note && <p className="num text-xs mt-2 text-stone-500">{e.note}</p>}
                  <div className="flex flex-wrap items-center gap-2 mt-3">
                    {e.jama > 0 && <span className="num text-xs rounded-full bg-[#DCE7DF] px-3 py-1">Jama {inr(e.jama)}</span>}
                    {e.udhaar > 0 && (
                      <span className="num text-xs rounded-full bg-[#F3E5DC] px-3 py-1">
                        Udhaar {inr(e.udhaar)}
                        {e.days ? ` · ${e.days}d` : ''}
                      </span>
                    )}
                    <button
                      onClick={() => setParchi(e)}
                      className="ml-auto text-xs font-semibold rounded-full px-3 py-1.5 text-white flex items-center gap-1"
                      style={{ background: t.c }}
                    >
                      <FileText size={13} />
                      WhatsApp Parchi
                    </button>
                  </div>
                  <AnimatePresence>
                    {e.warn && (
                      <motion.div
                        initial={{ opacity: 0, height: 0 }}
                        animate={{ opacity: 1, height: 'auto' }}
                        exit={{ opacity: 0, height: 0 }}
                        className="overflow-hidden"
                      >
                        <div className="mt-3 rounded-[22px] bg-[#E06D53]/15 border border-[#E06D53]/40 p-4">
                          <p className="flex items-center gap-2 font-bold text-[#B8452F] text-sm">
                            <ShieldAlert size={16} />
                            Saarthi Whisper
                          </p>
                          <p className="text-sm mt-1">{e.warn}</p>
                          <div className="flex gap-2 mt-3">
                            <button onClick={() => reject(e)} className="rounded-full bg-[#E06D53] text-white text-xs font-bold px-4 py-2">
                              Reject Deal
                            </button>
                            <button onClick={() => lock(e)} className="rounded-full bg-white text-xs font-bold px-4 py-2">
                              Lock Pakka Anyway
                            </button>
                          </div>
                        </div>
                      </motion.div>
                    )}
                  </AnimatePresence>
                </motion.div>
              ))}
            </AnimatePresence>
          </div>
          <aside className="glass rounded-[28px] p-4 h-[520px] flex-col hidden md:flex">
            <p className="text-xs font-bold text-emerald-700 mb-2">SAARTHI LIVE</p>
            {role === 'trader' && (
              <div className="mb-3 rounded-full bg-[#E06D53]/15 px-3 py-1.5 text-xs num w-fit">
                Ramesh Bhai: {inr(credit.ramesh.due)} overdue · 40d
              </div>
            )}
            <Feed msgs={msgs} />
          </aside>
        </div>
      </div>
      <div className="fixed bottom-0 inset-x-0 z-30 pb-4 px-3 flex flex-col items-center gap-3 pointer-events-none">
        <div className="pointer-events-auto flex gap-2 overflow-x-auto max-w-full pb-1">
          {PRESETS[role].map(p => (
            <button key={p} onClick={() => handle(p)} className="glass shrink-0 rounded-full px-4 py-2 text-xs max-w-[260px] truncate hover:bg-white">
              “{p}”
            </button>
          ))}
        </div>
        <AnimatePresence>
          {mic.listening && (
            <motion.div initial={{ opacity: 0, y: 10 }} animate={{ opacity: 1, y: 0 }} exit={{ opacity: 0 }} className="glass rounded-full px-5 py-2 text-sm">
              {mic.interim || 'Sun raha hoon…'}
            </motion.div>
          )}
        </AnimatePresence>
        <div className="pointer-events-auto glass rounded-full p-2 flex items-center gap-3">
          <Eq on={mic.listening} color={t.c} />
          <button
            onClick={mic.toggle}
            className="w-16 h-16 rounded-full grid place-items-center text-white active:scale-90 transition"
            style={{
              background: mic.listening ? '#3B8C6E' : t.c,
              boxShadow: mic.listening ? '0 0 0 10px rgba(59,140,110,.2)' : undefined,
            }}
          >
            <Mic />
          </button>
          <Eq on={mic.listening} color={t.c} />
        </div>
        {sa && <span className="text-[10px] rounded-full bg-amber-100 text-amber-800 px-3 py-1 font-semibold">Demo Standalone Mode</span>}
      </div>
      <AnimatePresence>
        {drawer && (
          <motion.div
            initial={{ x: '100%' }}
            animate={{ x: 0 }}
            exit={{ x: '100%' }}
            transition={sp}
            className="fixed right-0 top-0 bottom-0 w-full max-w-sm z-50 glass !bg-white/85 p-4 flex flex-col"
          >
            <div className="flex justify-between mb-3">
              <b>Saarthi Co-Pilot</b>
              <button onClick={() => setDrawer(false)}>
                <X />
              </button>
            </div>
            <Feed msgs={msgs} />
            <div className="flex gap-2 mt-3">
              <input
                value={txt}
                onChange={e => setTxt(e.target.value)}
                onKeyDown={e => {
                  if (e.key === 'Enter' && txt) {
                    handle(txt)
                    setTxt('')
                  }
                }}
                placeholder="Ramesh ka total kitna baaki hai?"
                className="flex-1 rounded-full px-4 py-2 text-sm bg-white outline-none"
              />
              <button
                onClick={() => {
                  if (txt) {
                    handle(txt)
                    setTxt('')
                  }
                }}
                className="rounded-full p-2.5 text-white bg-[#3B8C6E]"
              >
                <Send size={16} />
              </button>
            </div>
          </motion.div>
        )}
      </AnimatePresence>
      <AnimatePresence>
        {parchi && (
          <motion.div
            initial={{ opacity: 0 }}
            animate={{ opacity: 1 }}
            exit={{ opacity: 0 }}
            onClick={() => setParchi(null)}
            className="fixed inset-0 z-50 bg-black/20 backdrop-blur-sm grid place-items-center p-4"
          >
            <motion.div
              initial={{ scale: 0.9, y: 20 }}
              animate={{ scale: 1, y: 0 }}
              transition={sp}
              onClick={e => e.stopPropagation()}
              className="rounded-[28px] bg-[#E7F5DC] p-6 w-full max-w-xs shadow-xl"
            >
              <p className="text-[11px] font-bold text-emerald-800 mb-2">WHATSAPP PARCHI PREVIEW</p>
              <pre className="num text-sm whitespace-pre-wrap">
                {parchi.parchiText ||
                  `*ZABAAN PARCHI*\n${parchi.party}\n${parchi.item}\n${parchi.qty}${parchi.rate ? ` @ ₹${parchi.rate}` : ''}\n--------------\nTotal: ${inr(parchi.total)}\nJama: ${inr(parchi.jama)}\nUdhaar: ${inr(parchi.udhaar)}\nStatus: ${parchi.status}`}
              </pre>
              <button onClick={() => setParchi(null)} className="mt-4 w-full rounded-full bg-[#3B8C6E] text-white font-bold py-2">
                Bhejein
              </button>
            </motion.div>
          </motion.div>
        )}
      </AnimatePresence>
    </>
  )
}
