import { test, expect } from '@playwright/test';

// "/" is the portal's home, and Backstage's own pages are off (app-config.yaml): none of them may
// take "/" or stay reachable by URL beside the portal's pages under /ssp.

test('/ opens the portal home', async ({ page }) => {
  await page.goto('/');
  await expect(page).toHaveURL(/\/ssp\/?$/);
  await expect(page.getByRole('heading', { name: 'Not available' })).toHaveCount(0);
});

const HIDDEN = [
  '/catalog',
  '/catalog/default/component/example',
  '/catalog-import',
  '/catalog-graph',
  '/api-docs',
  '/create',
  '/create/tasks/1',
  '/docs',
  '/search',
  '/home',
  '/notifications',
  '/visualizer',
  '/oauth2',
];

for (const path of HIDDEN) {
  test(`${path} is not a page`, async ({ page }) => {
    await page.goto(path);
    await expect(page.getByText(/page not found/i)).toBeVisible();
  });
}

test('/settings stays (the rail links to it)', async ({ page }) => {
  await page.goto('/settings');
  await expect(page.getByText(/page not found/i)).toHaveCount(0);
});
