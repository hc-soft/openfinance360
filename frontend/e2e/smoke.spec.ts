import { expect, test } from '@playwright/test'

// The e-mail must be a server administrator (SERVER_ADMIN_EMAILS) or an invited administrator.
const EMAIL = process.env.E2E_EMAIL ?? 'e2e-admin@example.com'

test('sign in, create an account, record a deposit and see it on the dashboard', async ({ page }) => {
  const suffix = Date.now().toString(36)
  const account = `E2E savings ${suffix}`

  await page.goto('/login')
  await page.getByLabel('E-mail').fill(EMAIL)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible()

  // Account
  await page.getByRole('navigation').getByRole('link', { name: 'Accounts' }).click()
  await page.getByRole('button', { name: 'New account' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('Name').fill(account)
  await dialog.getByLabel('Institution').fill('E2E bank')
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(dialog).toBeHidden()
  await page.getByText(account).click()
  await expect(page.getByRole('heading', { name: account })).toBeVisible()

  // Position on a new balance-valued asset
  await page.getByRole('button', { name: 'Add a position' }).click()
  await dialog.getByRole('button', { name: 'New asset' }).click()
  await dialog.getByLabel('Name', { exact: true }).fill(`Savings book ${suffix}`)
  await dialog.getByLabel('Short label').fill(`SB_${suffix}`.toUpperCase())
  await dialog.getByLabel('Asset class').selectOption({ label: 'Regulated savings (livret)' })
  await dialog.getByRole('button', { name: 'Save' }).click()
  await expect(dialog).toBeHidden()

  // Deposit of 1,500, typed as a calculation
  await page.getByRole('button', { name: 'New operation' }).click()
  await dialog.getByLabel('Type').selectOption({ label: 'Deposit' })
  await dialog.getByLabel('Amount').fill('1000+500')
  await dialog.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(dialog).toBeHidden()
  await expect(page.getByRole('main').getByText('€1,500').first()).toBeVisible({ timeout: 20_000 })

  // A single position: its operations and its functions are on the account page, without a list of one line
  await expect(page.getByRole('tab', { name: 'Operations' })).toHaveAttribute('aria-selected', 'true')
  await expect(page.getByRole('tab', { name: 'Positions' })).toHaveCount(0)
  await page.getByRole('tab', { name: 'Asset' }).click()
  await expect(page.getByRole('heading', { name: 'DCA plan' })).toBeVisible()
  await expect(page.getByRole('button', { name: 'Edit position' })).toBeVisible()

  // The dashboard shows the account in the allocation
  await page.getByRole('navigation').getByRole('link', { name: 'Dashboard', exact: true }).click()
  await expect(page.getByText(account).first()).toBeVisible({ timeout: 20_000 })
})
