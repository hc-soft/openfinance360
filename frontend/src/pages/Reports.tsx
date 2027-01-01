import { useTranslation } from 'react-i18next'
import { useNavigate, useParams } from 'react-router'
import { Tabs } from '../components/Ui'
import WealthReport from './WealthReport'

/** The reports of the menu: a new one is a line here, a page of its own and its name in `reports.types`. */
const REPORTS = { wealth: WealthReport }
type ReportType = keyof typeof REPORTS
const TYPES = Object.keys(REPORTS) as ReportType[]

export default function Reports() {
  const { t } = useTranslation()
  const nav = useNavigate()
  const { type } = useParams()
  const current = TYPES.find((x) => x === type) ?? 'wealth'
  const Current = REPORTS[current]
  return (
    <>
      <div className="no-print">
        <Tabs label={t('nav.reports')} value={current} onChange={(x) => nav(`/reports/${x}`)} tabs={TYPES.map((x) => ({ id: x, label: t(`reports.types.${x}`) }))} />
      </div>
      <Current />
    </>
  )
}
