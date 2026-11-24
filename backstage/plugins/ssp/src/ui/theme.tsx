// Light and dark Material UI themes in the portal's style, for what still renders with Material UI
// (form fields, dialogs, menus, and the Backstage pages that are not SSP's: catalog, templates).
import { ReactNode } from 'react';
import { createUnifiedTheme, pageTheme as defaultPageThemes, palettes, PageTheme, UnifiedThemeProvider, defaultTypography } from '@backstage/theme';

const FONT = 'Inter, "Segoe UI", system-ui, -apple-system, Roboto, "Helvetica Neue", Arial, sans-serif';

const tokens = {
  light: { bg: '#f6f7f9', paper: '#ffffff', border: '#e4e7ec', text: '#101828', text2: '#475467', accent: '#2f54eb', accentDark: '#2442c9', nav: '#0f1420' },
  dark: { bg: '#0b0e14', paper: '#121620', border: '#232a38', text: '#e8eaef', text2: '#b4bbc8', accent: '#6b8cff', accentDark: '#87a1ff', nav: '#090c12' },
};

function create(variant: 'light' | 'dark') {
  const t = tokens[variant];
  // Every Backstage page theme gets a plain header: no wave image, no gradient.
  const plain: PageTheme = { colors: [t.paper, t.paper], shape: 'none', backgroundImage: 'none', fontColor: t.text };
  const pageTheme = Object.fromEntries(Object.keys(defaultPageThemes).map(k => [k, plain]));
  return createUnifiedTheme({
    palette: {
      ...palettes[variant],
      type: variant,
      mode: variant,
      primary: { main: t.accent, dark: t.accentDark },
      secondary: { main: variant === 'light' ? '#0e9384' : '#2ed3b7' },
      background: { default: t.bg, paper: t.paper },
      text: { primary: t.text, secondary: t.text2 },
      divider: t.border,
      navigation: { ...palettes[variant].navigation, background: t.nav, indicator: '#6b8cff', color: '#c3c9d5', selectedColor: '#ffffff' },
    } as any,
    fontFamily: FONT,
    defaultPageTheme: 'home',
    pageTheme,
    typography: {
      ...defaultTypography,
      fontFamily: FONT,
      h1: { ...defaultTypography.h1, fontSize: 28, fontWeight: 600 },
      h2: { ...defaultTypography.h2, fontSize: 22, fontWeight: 600 },
      h3: { ...defaultTypography.h3, fontSize: 18, fontWeight: 600 },
      h4: { ...defaultTypography.h4, fontSize: 16, fontWeight: 600 },
      h5: { ...defaultTypography.h5, fontSize: 15, fontWeight: 600 },
      h6: { ...defaultTypography.h6, fontSize: 14, fontWeight: 600 },
    },
    components: {
      MuiButton: {
        styleOverrides: {
          root: { textTransform: 'none', borderRadius: 6, fontWeight: 500, boxShadow: 'none' },
          contained: { boxShadow: 'none', '&:hover': { boxShadow: 'none' } },
        },
      },
      MuiPaper: { styleOverrides: { rounded: { borderRadius: 8 }, elevation1: { boxShadow: `0 1px 2px rgba(16,24,40,.05)`, border: `1px solid ${t.border}` } } },
      MuiCard: { styleOverrides: { root: { borderRadius: 8 } } },
      MuiTab: { styleOverrides: { root: { textTransform: 'none', fontWeight: 500, minWidth: 0 } } },
      MuiChip: { styleOverrides: { root: { borderRadius: 6, fontWeight: 500 } } },
      MuiOutlinedInput: { styleOverrides: { root: { borderRadius: 6 } } },
      MuiDialog: { styleOverrides: { paper: { borderRadius: 10 } } },
      MuiTableCell: { styleOverrides: { head: { textTransform: 'none', fontWeight: 500 } } },
    } as any,
  });
}

const light = create('light');
const dark = create('dark');

export const SspLightThemeProvider = ({ children }: { children: ReactNode }) => (
  <UnifiedThemeProvider theme={light}>{children}</UnifiedThemeProvider>
);

export const SspDarkThemeProvider = ({ children }: { children: ReactNode }) => (
  <UnifiedThemeProvider theme={dark}>{children}</UnifiedThemeProvider>
);
