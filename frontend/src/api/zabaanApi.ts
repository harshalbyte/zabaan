export type BackendRole = 'TRADER' | 'TECHNICIAN' | 'CONTRACTOR'

export const ROLE_CREDENTIALS: Record<'trader' | 'tech' | 'contractor', { phone: string; role: BackendRole }> = {
  trader: { phone: '9810012345', role: 'TRADER' },
  tech: { phone: '9899023456', role: 'TECHNICIAN' },
  contractor: { phone: '9811034567', role: 'CONTRACTOR' },
}

export interface BackendLedgerEntry {
  id: string
  merchantId: string
  role: BackendRole
  partyName: string
  itemName: string
  quantity: number
  unit: string
  unitRate: number
  totalAmount: number
  paidAmount: number
  udhaarAmount: number
  status: 'DRAFT' | 'SAARTHI_FLAGGED' | 'CONFIRMED_PAKKA'
  rawUtterance?: string
  saarthiWarning?: string | null
  whatsappParchiText?: string | null
}

export interface BackendVoiceResponse {
  intent: string
  updatedEntry?: BackendLedgerEntry | null
  diagnosticLog?: {
    id: string
    applianceType?: string
    errorCode?: string
    symptomSummary?: string
    recommendedSteps?: string
    estimatedPartCost?: number
  } | null
  saarthiAlert?: {
    severity: 'NONE' | 'WARNING' | 'CRITICAL'
    headline: string
    spokenReplyHinglish: string
  } | null
  whatsappParchi?: string | null
  needsClarification: boolean
}

export interface BackendSummaryResponse {
  merchantId: string
  merchantName: string
  businessName: string
  role: BackendRole
  todaysTotalSales: number
  totalUdhaarPending: number
  flaggedAlertsCount: number
  recentEntries: BackendLedgerEntry[]
  partyBalances: Array<{
    id: string
    partyName: string
    totalPendingUdhaar: number
    overdueDays: number
  }>
}

const BASE = ''
let standalone = false
export const isStandalone = () => standalone

async function call<T = any>(path: string, init?: RequestInit): Promise<T | null> {
  const c = new AbortController()
  const to = setTimeout(() => c.abort(), 3500)
  try {
    const r = await fetch(BASE + path, {
      ...init,
      headers: { 'Content-Type': 'application/json', ...(init?.headers || {}) },
      signal: c.signal,
    })
    if (!r.ok) throw new Error(String(r.status))
    standalone = false
    return (await r.json()) as T
  } catch {
    standalone = true
    return null
  } finally {
    clearTimeout(to)
  }
}

export const api = {
  health: () => call<{ status: string }>('/api/health'),
  login: (roleKey: 'trader' | 'tech' | 'contractor') =>
    call<{ user: { id: string; saarthiEnabled: boolean; role: BackendRole } }>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify(ROLE_CREDENTIALS[roleKey]),
    }),
  setSaarthi: (id: string, enabled: boolean) =>
    call(`/api/auth/${id}/saarthi`, { method: 'PATCH', body: JSON.stringify({ enabled }) }),
  summary: (id: string) => call<BackendSummaryResponse>(`/api/ledger/${id}/summary`),
  lockEntry: (entryId: string) =>
    call<{ entry: BackendLedgerEntry; whatsappParchiText: string }>(`/api/ledger/entries/${entryId}/lock`, {
      method: 'POST',
    }),
  voice: (body: {
    merchantId: string
    transcript: string
    confidence?: number
    activeEntryId?: string | null
    roomDimensions?: string | null
  }) => call<BackendVoiceResponse>('/api/voice/process', { method: 'POST', body: JSON.stringify(body) }),
}
