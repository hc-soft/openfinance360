import i18n from 'i18next'
import LanguageDetector from 'i18next-browser-languagedetector'
import { initReactI18next } from 'react-i18next'

// Adding a language = adding a JSON file in ./locales (and its list labels in the database).
const files = import.meta.glob('./locales/*.json', { eager: true }) as Record<string, { default: Record<string, unknown> }>
const resources = Object.fromEntries(
  Object.entries(files).map(([path, mod]) => [path.match(/([a-z-]+)\.json$/i)![1], { translation: mod.default }]),
)
export const LANGUAGES = Object.keys(resources)

i18n
  .use(LanguageDetector)
  .use(initReactI18next)
  .init({
    resources,
    fallbackLng: 'en',
    supportedLngs: LANGUAGES,
    nonExplicitSupportedLngs: true,
    interpolation: { escapeValue: false },
    detection: { order: ['localStorage', 'navigator'], lookupLocalStorage: 'of360.lang', caches: [] },
  })

export default i18n
