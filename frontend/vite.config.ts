/// <reference types="vitest/config" />
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import { execSync } from 'node:child_process'
import { readFileSync } from 'node:fs'

// Version shown in the app, same rule as the backend (build.gradle.kts): a release build (CI on a v* tag)
// passes RELEASE_VERSION and shows "0.3.0"; any other build shows its build time in UTC, "0.3.0+20261221-1130".
function gitCommit(): string | null {
  const env = process.env.GIT_COMMIT?.trim()
  if (env) return env.slice(0, 7)
  try {
    return execSync('git rev-parse HEAD', { stdio: ['ignore', 'pipe', 'ignore'] }).toString().trim().slice(0, 7) || null
  } catch {
    return null
  }
}
const commit = gitCommit()
const release = process.env.RELEASE_VERSION?.trim().replace(/^v/, '')
const pkg = JSON.parse(readFileSync(new URL('./package.json', import.meta.url), 'utf8')) as { version: string }
const buildTime = new Date()
const buildStamp = buildTime.toISOString().slice(0, 16).replace(/-/g, '').replace('T', '-').replace(':', '')
const appVersion = release || `${pkg.version}+${buildStamp}`

const backend = process.env.BACKEND_URL ?? 'http://localhost:8080'

export default defineConfig({
  plugins: [react()],
  define: {
    __APP_VERSION__: JSON.stringify(appVersion),
    __APP_COMMIT__: JSON.stringify(commit),
    __APP_BUILD_TIME__: JSON.stringify(buildTime.toISOString()),
  },
  server: {
    port: 5173,
    proxy: {
      '/api': backend,
      '/oauth2': backend,
      '/login/oauth2': backend,
    },
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
  },
})
