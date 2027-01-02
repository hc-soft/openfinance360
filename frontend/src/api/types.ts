export type Role = 'ADMIN' | 'USER' | 'READER'
export type Access = 'NONE' | 'READ' | 'WRITE'
export type Dec = number | string

export interface Membership { workspaceId: number; workspaceName: string; role: Role; active: boolean }
export interface Me {
  userId: number; email: string; name: string; locale: string | null; theme: string
  serverAdmin: boolean; workspaces: Membership[]; languages: string[]
}
export interface Permissions {
  workspaceId: number; role: Role; canManageWorkspace: boolean; canCreateAccounts: boolean; accounts: Record<string, Access>
}
export interface ListValue {
  listValueId: number; listType: string; code: string; sortOrder: number; system: boolean; active: boolean
  attributes: Record<string, unknown>; labels: Record<string, string>
  /** TAG values: their category (TAG_DIMENSION value). */
  parentId?: number | null
}
export interface Currency { currencyId: number; code: string; symbol: string; decimals: number; active: boolean }
/** Trend line of the charts: smoothed over a tenth, a quarter or half of the period shown, a straight line, or none. */
export type TrendMode = 'OFF' | 'SHORT' | 'MEDIUM' | 'LONG' | 'LINEAR'
export interface Workspace {
  workspaceId: number; name: string; defaultCurrency: string; defaultLocale: string; timezone: string
  socialChargesRate: Dec; closedPositionThreshold: Dec; enabledPriceConnectors: string[]
  trendMode: TrendMode
}
export interface Member { userId: number; email: string; name: string; role: Role; active: boolean; lastLoginAt: string | null }
export interface Holder { holderId: number; name: string; userId: number | null }
export interface Account {
  accountId: number; name: string; holderId: number; holderName: string; institution: string | null
  accountTypeId: number; accountTypeCode: string; currency: string; openingDate: string | null; closed: boolean
  comment: string | null; access: Access
  /** Yearly management fee on units of account (0.0075 = 0.75 %), deducted in projections. */
  managementFeeRate: Dec | null
  /** Trend line of its value chart; null = as the workspace. */
  trendMode: TrendMode | null
  /** Deferred debit cards: the account that pays them, and the days of the month (31 = last day). */
  settlementAccountId?: number | null
  cardCutoffDay?: number | null
  cardDebitDay?: number | null
}
/** The purchases of one period of a deferred debit card. bankOperationId: the line of the current account that already paid it. */
export interface CardStatement { cutoff: string; debitDate: string; total: Dec; remaining: Dec; closed: boolean; bankOperationId: number | null }
export interface CardOverview {
  accountId: number; name: string; currency: string; settlementAccountId: number | null; settlementAccountName: string | null
  toDebit: Dec; nextDebitDate: string | null; nextDebitAmount: Dec | null; statements: CardStatement[]
}
/** Bank details to give to someone who pays into the account, with the complete IBAN. */
export interface BankDetails { source: 'MANUAL' | 'BANK'; iban: string; bic: string | null; holder: string; label: string | null }
/** iban and bic: typed by hand. details: what to show (the IBAN typed by hand, otherwise the linked bank accounts'). */
export interface AccountBankDetails { iban: string | null; bic: string | null; details: BankDetails[] }
export interface PeriodGain { gain: Dec; pct: Dec | null; twr: Dec | null }
export interface AccountFigures {
  value: Dec; netDeposits: Dec; totalGain: Dec; totalGainPct: Dec | null; twr: Dec | null; xirr: Dec | null
  accruedInterest: Dec; accruedInterestNet: Dec; periodGain: PeriodGain | null
}
export interface AccountWithFigures { account: Account; figures: AccountFigures; positionCount: number }
export type ValuationMode = 'MARKET_PRICE' | 'BALANCE'
export type InterestMethod = 'DAILY' | 'FORTNIGHT' | 'NONE'
export interface Asset {
  assetId: number; name: string; code: string; isin: string | null; priceKey: string | null
  assetClassId: number; assetClassCode: string; valuationMode: ValuationMode; priceSource: string; currency: string
  familyId: number | null; tags: string[]; url: string | null; interestMethod: InterestMethod; capitalisation: string
  /** Social charges rate on interest (0.172 = 17.2 %); null = the workspace rate. */
  socialChargesRate: Dec | null
  /** Yearly ongoing charges of a fund or ETF (0.002 = 0.20 %), deducted in projections. */
  ongoingChargesRate: Dec | null
  lastPrice: Dec | null; lastPriceDate: string | null; lastFetchFailed: boolean; positionCount: number
  categoryTagIds: number[]
  /** Asset type whose projection assumptions the asset follows. */
  assetTypeId: number | null; assetTypeName: string | null
  /** Trend line of its price chart; null = as the workspace. */
  trendMode: TrendMode | null
}
export interface AssetPrice {
  assetPriceId: number; assetId: number; assetCode: string; isin: string | null; priceKey: string | null
  priceDate: string; price: Dec; subscriptionPrice: Dec | null; source: string; comment: string | null
}
/** Price of an asset at both ends of a period; no change without two prices to compare. */
export interface PriceChange {
  assetId: number; startDate: string; startPrice: Dec; endDate: string; endPrice: Dec; change?: Dec | null
}
export interface Position {
  positionId: number; accountId: number; accountName: string; assetId: number; assetName: string; assetCode: string
  assetClassId: number; assetClassCode: string; familyId: number | null; currency: string; valuationMode: ValuationMode
  interestMethod: InterestMethod; interestMethodOverride: InterestMethod | null; rateCycle: string
  incomeDestinationPositionId: number | null; closed: boolean
  /** Effective category values (own, else the asset's); overrides are those set on the position. */
  categoryTagIds: number[]; categoryOverrideIds: number[]
  /** Effective social charges rate on interest: the asset's, else the workspace's. */
  socialChargesRate: Dec
  /** Its account's type allows operation categories (current accounts, savings). */
  categoriesEnabled?: boolean
}
export interface PositionSummary {
  value: Dec; quantity: Dec | null; price: Dec | null; netDeposits: Dec; costBasis: Dec; accruedInterest: Dec
  unrealisedGain: Dec; realisedGain: Dec; income: Dec; feesAndTaxes: Dec; totalGain: Dec; withdrawalGainShare: Dec
  totalGainPct: Dec | null; twr: Dec | null; xirr: Dec | null
}
export interface PositionRate { positionRateId: number; positionId: number; annualRate: Dec; effectiveDate: string; endDate: string | null; comment: string | null }
export interface InheritedRate { source: 'ASSET' | 'TYPE'; ownerName: string; annualRate: Dec; effectiveDate: string; endDate?: string | null; comment?: string | null }
/** [inheritedRates]: dated rates of the asset and of its type, which apply too (a position rate wins on the same start date). */
export interface PositionDetail { position: Position; summary: PositionSummary; rates: PositionRate[]; inheritedRates?: InheritedRate[] }
export interface Operation {
  operationId: number; positionId: number; accountId: number; accountName: string; assetCode: string
  operationDate: string; valueDate: string; operationTypeId: number; operationTypeCode: string
  amount: Dec; quantity: Dec | null; unitPrice: Dec | null; fees: Dec | null; transferId: string | null
  /** Who is paid or pays (current accounts, savings…); elsewhere null, the text is in the comment. */
  payee?: string | null
  comment: string | null; source: string; sourceFile: string | null
  /** Balance of the position after this operation (balance positions only). */
  balance?: Dec | null
  /** Category lines; their amounts add up to the operation's amount. */
  splits?: OperationSplit[]
}
export interface OperationSplit { categoryId: number | null; amount: Dec; memo?: string | null }
export type CategoryKind = 'INCOME' | 'EXPENSE'
/** Budget category: Income / Expense > Category > Subcategory (parentId set). */
export interface OperationCategory {
  categoryId: number; parentId: number | null; kind: CategoryKind; name: string
  familyId: number | null; effectiveFamilyId: number | null; sortOrder: number; active: boolean; comment: string | null
  /** "Category" or "Category:Subcategory". */
  path: string; usage: number
}
export interface Summary {
  asOf: string; currency: string; periodStart: string | null; value: Dec; netDeposits: Dec; totalGain: Dec
  totalGainPct: Dec | null; periodGain: PeriodGain; gainsByPeriod: Record<string, PeriodGain>
  estimatedInterest: Dec; estimatedInterestNet: Dec; otherCurrencies: string[]; priceWarnings: string[]; pendingRecompute: number
}
export interface SeriesPoint { date: string; value: Dec; netDeposits: Dec; cumulativeGain: Dec }
export interface GroupSeries { key: string; label: string | null; points: { first: string; second: Dec }[] }
export interface PositionLine {
  positionId: number; accountId: number; accountName: string; assetId: number; assetName: string; assetCode: string
  assetClassId: number; assetClassCode: string; familyId: number | null; currency: string; closed: boolean
  value: Dec; netDeposits: Dec; totalGain: Dec; totalGainPct: Dec | null; accruedInterest: Dec; accruedInterestNet: Dec; quantity: Dec | null; price: Dec | null
  estimated: boolean; weight: Dec | null; categoryTagIds: number[]
}
export interface Allocation { key: string; id?: number | null; value: Dec; weight: Dec | null }
export interface CategoryAllocation { dimensionId: number; items: Allocation[] }
export interface GlobalDashboard {
  summary: Summary; series: SeriesPoint[]; gainByClass: GroupSeries[]; positions: PositionLine[]
  allocationByClass: Allocation[]; allocationByAccount: Allocation[]; allocationByCategory: CategoryAllocation[]
  netWorth?: NetWorth
}
/** Property (share held of its value) or loan (share borne of the capital still due); kind = usage or loan kind. */
export interface NetWorthItem { id: number; name: string; kind: string; value: Dec }
export interface NetWorthPoint { date: string; financial: Dec; realEstate: Dec; debt: Dec }
/**
 * Financial wealth + real estate − loans. available: the workspace has properties or loans; included: they are counted
 * (no filter). financial excludes positions replaced by a property; allocationByClass covers the gross wealth (key PROPERTIES).
 */
export interface NetWorth {
  available: boolean; included: boolean; financial: Dec; realEstate: Dec; debt: Dec; gross: Dec; net: Dec
  properties: NetWorthItem[]; loans: NetWorthItem[]; replacedPositionIds: number[]; allocationByClass: Allocation[]; series: NetWorthPoint[]
}
/** What the dashboard totals: net worth, gross wealth (with real estate) or financial wealth alone. */
export type WealthView = 'NET' | 'GROSS' | 'FINANCIAL'
export interface AssetRow {
  assetId: number; assetName: string; assetCode: string; familyId: number | null; positionIds: number[]
  value: Dec; weight: Dec | null; netDeposits: Dec; gains: Record<string, PeriodGain>; totalGain: Dec; totalGainPct: Dec | null; twr: Dec | null
}
export interface DetailedDashboard { valueByFamily: GroupSeries[]; assets: AssetRow[] }
export interface CustomDashboard { customDashboardId: number; name: string; layout: Widget[]; sortOrder: number }
export interface Widget { type: string; period?: string; accounts?: number[] }
export interface EmailSettings {
  enabled: boolean; frequency: string; dayOfWeek: number; dayOfMonth: number; recipientUserIds: number[]
  smtpHost: string | null; smtpPort: number | null; smtpUsername: string | null; smtpPasswordSet: boolean
  smtpFrom: string | null; smtpStarttls: boolean; lastSentOn: string | null
}
export interface RecurringTemplate {
  recurringTemplateId: number; positionId: number; operationTypeId: number; operationTypeCode: string
  destinationPositionId: number | null; amount: Dec; frequency: string; nextDate: string; comment: string | null; active: boolean
  endDate?: string | null
}
export interface PreviewRow {
  date: string; amount: Dec; quantity: Dec | null; operationTypeId: number; operationTypeCode: string; payee?: string | null; comment: string | null; duplicate: boolean
  externalId?: string | null; importHash?: string | null; bankLabel?: string | null
  /** How the line matched an operation already on the position. */
  match?: 'EXTERNAL_ID' | 'HASH' | 'SAME_DAY' | 'NEAR_DATE' | null
  matchedOperationId?: number | null; matchedDate?: string | null
  /** QIF category of the line, or its split lines. */
  category?: string | null; splits?: { category: string | null; memo: string | null; amount: Dec }[] | null
}
export type ImportAction = 'IMPORT' | 'LINK' | 'SKIP'
export interface ImportPreview { fileName: string; rows: PreviewRow[]; accountRef?: string | null; mappedPositionId?: number | null }
export const PERIODS = ['1D', '1W', '1M', '3M', '6M', 'YTD', '1Y', '3Y', '5Y', '10Y', 'ALL'] as const
export type PeriodCode = (typeof PERIODS)[number]

// ---------------------------------------------------------------- projections
/** Percentiles of the long-run annualised return: P10, P25, P50 (median), P75. */
export type Scenario = 'PESSIMISTIC' | 'PRUDENT' | 'CENTRAL' | 'OPTIMISTIC'
export const SCENARIOS: Scenario[] = ['PESSIMISTIC', 'PRUDENT', 'CENTRAL', 'OPTIMISTIC']
export const PERCENTILE: Record<Scenario, number> = { PESSIMISTIC: 10, PRUDENT: 25, CENTRAL: 50, OPTIMISTIC: 75 }
export type ProjectionKind = 'RATE' | 'MARKET'
/** Rates as fractions (0.05 = 5 %); missing = not set. */
export interface ScenarioRates { pessimistic?: Dec | null; prudent?: Dec | null; central?: Dec | null; optimistic?: Dec | null }
export interface ProjectionRate { projectionRateId: number; ownerId: number; annualRate: Dec; effectiveDate: string; endDate?: string | null; comment?: string | null }
export interface AssetProjection {
  assetId: number | null; assetTypeId: number | null; assetTypeName: string | null; kind: ProjectionKind; growth: ScenarioRates; yield: ScenarioRates
  /** What an empty value follows: the asset type's value, else the class default. */
  defaultGrowth: ScenarioRates; defaultYield: ScenarioRates; comment?: string | null; rates: ProjectionRate[]
  /** Dated rates of the asset's type, which apply too. */
  typeRates: ProjectionRate[]
}
export interface AssetType {
  assetTypeId: number; name: string; assetClassId: number; assetClassCode: string; kind: ProjectionKind
  growth: ScenarioRates; yield: ScenarioRates; comment: string | null; rates: ProjectionRate[]
  assets: { assetId: number; name: string; code: string }[]
  /** Tax and social charges on interest (0.314 = 31.4 %); null = the workspace rate. */
  socialChargesRate: Dec | null
}
export type Frequency = 'MONTHLY' | 'QUARTERLY' | 'SEMIANNUAL' | 'YEARLY'
/** A DCA simulation of the Projections page: a yearly amount on an asset class or an asset. */
/** A DCA simulation: [amount] paid in at each payment, every [frequency]. */
export interface DcaSimulation { target: 'CLASS' | 'ASSET'; id: number; amount: string; frequency: Frequency }
export interface HistoricalReturn { from: string; to: string; years: Dec; annualReturn: Dec; source: string }
/**
 * Wealth on a date: total = gross (financial + real estate); net = total − debt; exRealEstate = total − realEstate.
 * byClass is keyed by asset class id, plus PROPERTIES (the properties) and RENTAL_CASH (rents kept as cash).
 */
export interface ProjectionPoint {
  date: string; total: Dec; contributions: Dec; byClass: Record<string, Dec>
  realEstate: Dec; debt: Dec; net: Dec; exRealEstate: Dec
}
export interface PositionProjection {
  positionId: number; accountName: string; assetId: number; assetName: string; assetCode: string; assetClassId: number
  kind: ProjectionKind; value: Dec; atHorizons: Record<Scenario, Dec[]>; growth: ScenarioRates; yield: ScenarioRates; customised: boolean
  assetTypeName?: string | null
  /** Yearly fees deducted: account management fee on units of account + ongoing charges. */
  feeRate?: Dec
}
export interface ProjectedFlowLine {
  positionId?: number | null; fromPositionId?: number | null; amount: Dec; months: number; next: string
  source: 'RECURRING' | 'MONTHLY' | 'SIMULATION' | 'RENT' | 'LOAN' | 'DCA_YEAR' | 'EVENT'; until?: string | null; label?: string | null
  /** Years replaced by a DCA per year. */
  skipYears?: number[]
  /** EVENT without position: spread over the wealth pro rata (amount signed). */
  prorata?: boolean
}
export interface DcaYear { dcaYearId: number; assetId: number; assetName: string; assetCode: string; year: number; /** Per payment, following the frequency. */ amount: Dec; /** What a full year pays in. */ yearlyAmount: Dec; frequency: Frequency; comment: string | null }
export interface ProjectionEvent { eventId: number; label: string; eventDate: string; amount: Dec; positionId: number | null; comment: string | null }
export interface ProjectionPlan { dcaYears: DcaYear[]; events: ProjectionEvent[] }
export interface PropertyProjection {
  propertyId: number; name: string; usage: PropertyUsage; ownershipPct: Dec; value: Dec; atHorizons: Record<Scenario, Dec[]>
  growth: ScenarioRates; yearlyNetIncome: Dec | null
}
export interface LoanProjection { loanId: number; name: string; kind: LoanKind; balance: Dec; atHorizons: Dec[]; monthlyPayment: Dec; endDate: string | null }
export interface ProjectionResult {
  asOf: string; currency: string; years: number; horizons: number[]; startValue: Dec
  scenarios: { scenario: Scenario; points: ProjectionPoint[] }[]
  positions: PositionProjection[]; flows: ProjectedFlowLine[]; otherCurrencies: string[]
  /** With DCA simulations: the central scenario without them. */
  baseline?: ProjectionPoint[] | null
  unmatchedSimulations: number[]
  /** Average annualised return of each scenario over the horizon: current holdings alone, net of charges (null without value). */
  averageReturns: { scenario: Scenario; percentile: number; annualReturn: Dec | null }[]
  properties: PropertyProjection[]; loans: LoanProjection[]
}

// ---------------------------------------------------------------- real estate and loans
export type PropertyUsage = 'MAIN_RESIDENCE' | 'SECONDARY_RESIDENCE' | 'RENTAL'
export const PROPERTY_USAGES: PropertyUsage[] = ['MAIN_RESIDENCE', 'SECONDARY_RESIDENCE', 'RENTAL']
export type LoanKind = 'MORTGAGE' | 'CAR' | 'CONSUMER' | 'OTHER'
export const LOAN_KINDS: LoanKind[] = ['MORTGAGE', 'CAR', 'CONSUMER', 'OTHER']
export type PrepaymentMode = 'REDUCE_DURATION' | 'REDUCE_INSTALMENT'
export interface PropertyValue { propertyValueId: number; valueDate: string; value: Dec; comment: string | null }
export interface RentalFigures {
  grossRent: Dec; vacancy: Dec; management: Dec; charges: Dec; netIncome: Dec
  grossYield: Dec | null; netYield: Dec | null; netYieldOnCost: Dec | null; cashFlow: Dec | null
}
export interface Property {
  propertyId: number; name: string; usage: PropertyUsage; ownershipPct: Dec; positionId: number | null
  acquisitionDate: string | null; acquisitionPrice: Dec | null; acquisitionFees: Dec | null
  growth: ScenarioRates; defaultGrowth: ScenarioRates
  monthlyRent: Dec | null; rentGrowth: Dec | null; vacancyPct: Dec | null; managementPct: Dec | null
  propertyTax: Dec | null; condoFees: Dec | null; insurance: Dec | null; otherCharges: Dec | null; incomePositionId: number | null
  comment: string | null; values: PropertyValue[]
  currentValue: Dec | null; currentValueDate: string | null; heldValue: Dec | null; loanBalance: Dec; rental: RentalFigures | null
}
export interface LoanPrepayment { loanPrepaymentId: number; prepaymentDate: string; amount: Dec; mode: PrepaymentMode; fees: Dec; comment: string | null }
export type LoanChangeEffect = 'KEEP_END_DATE' | 'KEEP_INSTALMENT' | 'SET_DURATION' | 'SET_INSTALMENT'
export const LOAN_CHANGE_EFFECTS: LoanChangeEffect[] = ['KEEP_END_DATE', 'KEEP_INSTALMENT', 'SET_DURATION', 'SET_INSTALMENT']
export interface LoanChange {
  loanChangeId: number; changeDate: string; annualRate: Dec | null; effect: LoanChangeEffect; durationMonths: number | null
  instalment: Dec | null; insuranceMonthly: Dec | null; fees: Dec; comment: string | null
}
export interface ScheduleRow { number: number; date: string; instalment: Dec; interest: Dec; principal: Dec; insurance: Dec; prepayment: Dec; fees: Dec; balance: Dec; rate: Dec }
export interface Loan {
  loanId: number; name: string; kind: LoanKind; propertyId: number | null; principal: Dec; annualRate: Dec; durationMonths: number; startDate: string
  insuranceMonthly: Dec; ownershipPct: Dec; paymentPositionId: number | null; comment: string | null; prepayments: LoanPrepayment[]
  changes: LoanChange[]
  instalment: Dec; currentInstalment: Dec; currentRate: Dec; currentInsurance: Dec; endDate: string; balance: Dec; totalInterest: Dec; totalInsurance: Dec; totalCost: Dec
  schedule?: ScheduleRow[] | null
}

// ---------------------------------------------------------------- bank synchronisation
export type BankConnectionStatus = 'PENDING' | 'OK' | 'TO_RENEW' | 'ERROR' | 'DISABLED'
export interface BankSyncStatus { woobConfigured: boolean }
export interface WoobField { name: string; label: string; secret: boolean; required: boolean; default: string | null; choices: { value: string; label: string }[] | null; regexp: string | null }
export interface WoobModule { name: string; label: string; fields: WoobField[] }
/** What the bank asks before going on: a code (SMS, e-mail) or a validation in its app. */
export interface WoobPrompt { kind: 'CODE' | 'APP' | string; message: string; fields: string[] }
export interface ExternalAccount {
  externalAccountId: number; label: string | null; kind: string | null; currency: string | null; ignored: boolean
  /** The app's account it is linked to, and the balance position its transactions are recorded on (null = balance only). */
  accountId?: number | null; positionId?: number | null
  lastBalance: Dec | null; lastBalanceDate: string | null; syncedUntil: string | null
  /** The linked account's value in the app today, without estimated interest. */
  appBalance: Dec | null
  /** An opening balance can bring the account to the bank's balance (single balance position). */
  canReconcile: boolean
  suggestedAccountType: string; suggestedAssetClass: string
  identity: BankAccountIdentity
}
/** What tells a bank account apart, as the bank gives it; the IBAN comes masked. */
export interface BankAccountIdentity { iban: string | null; number: string | null; owner: string | null; ownership: string | null; openingDate: string | null }
/** A bank account linked to an app account. */
export interface LinkedBankAccount {
  externalAccountId: number; positionId?: number | null; connectionName: string; module: string | null; label: string | null; kind: string | null
  lastBalance: Dec | null; lastBalanceDate: string | null; syncedUntil: string | null; identity: BankAccountIdentity
}
export interface BankConnection {
  bankConnectionId: number; name: string; connector: string; module: string | null; status: BankConnectionStatus
  lastSyncAt: string | null; lastError: string | null; prompt: WoobPrompt | null; fields: Record<string, string>; accounts: ExternalAccount[]
}
export interface SyncRun {
  syncRunId: number; bankConnectionId: number | null; positionId: number | null; kind: 'FILE' | 'SYNC'; fileName: string | null; startedAt: string
  readCount: number; createdCount: number; linkedCount: number; skippedCount: number; success: boolean; message: string | null
}
export interface SyncResult { accounts: number; read: number; created: number; linked: number; errors: string[]; prompt: WoobPrompt | null
  /** Money only: lines changed in Money since they were recorded, left as they are. */ changed: number
}
/** The `fields` of a Microsoft Money connection; `stored`: an uploaded file is on the server now. */
export interface MoneyFields { file: string; excluded: string; source: 'UPLOAD' | 'FOLDER'; keepFile: 'true' | 'false'; stored: 'true' | 'false' }
export interface MoneyFileInfo { name: string; size: number; modifiedAt: string }
export interface MoneyPreviewLine { date: string; amount: Dec; label: string }
/** What a synchronisation from Money would do for a linked account. */
export interface MoneyAccountPlan {
  externalAccountId: number; label: string | null; currency: string | null; first: boolean
  /** First sync: older lines missing from the app are left out. */ since?: string | null
  read: number; newLines: MoneyPreviewLine[]; matched: number; leftOut: number; changed: MoneyPreviewLine[]
}

export interface ReportFigures { fromValue: Dec; toValue: Dec; change: Dec; flows: Dec; gain: Dec; income: Dec; fees: Dec; capital: Dec; pct?: Dec | null }
export interface ReportLine { positionId: number; accountId: number; accountName: string; assetName: string; figures: ReportFigures }
export interface ReportSection { id?: number | null; name?: string | null; figures: ReportFigures; lines: ReportLine[] }
export interface ReportItem { id: number; name: string; kind: string; fromValue: Dec; toValue: Dec }
export interface Report {
  from: string; to: string; currency: string; view: WealthView
  sections: ReportSection[]; cards?: ReportSection | null; financial: ReportFigures; properties: ReportItem[]; loans: ReportItem[]
  totalFrom: Dec; totalTo: Dec; realEstateAvailable: boolean; realEstateIncluded: boolean; otherCurrencies: string[]; pendingRecompute: number
}
