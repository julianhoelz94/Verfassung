import type { UiMessage } from './messages';

export const adminSections = ['overview', 'users', 'tokens', 'settings', 'legal', 'access'] as const;
export type AdminSection = (typeof adminSections)[number];

type SectionDetails = { href: string; label: UiMessage; title?: UiMessage; description: UiMessage };

export const adminSectionDetails: Record<AdminSection, SectionDetails> = {
  overview: {
    href: '/admin',
    label: { de: 'Übersicht', en: 'Overview' },
    description: { de: 'Menschen, Zugänge und die Website verwalten.', en: 'Manage people, access and the website.' },
  },
  users: {
    href: '/admin/users',
    label: { de: 'Benutzer', en: 'Users' },
    title: { de: 'Benutzerkonten', en: 'User accounts' },
    description: { de: 'Konten finden, Rollen verwalten und neue Personen einladen.', en: 'Find accounts, manage roles and invite new people.' },
  },
  tokens: {
    href: '/admin/service-tokens',
    label: { de: 'Dienst-Tokens', en: 'Service tokens' },
    description: { de: 'Maschinelle Zugänge getrennt von persönlichen Konten verwalten.', en: 'Manage machine access separately from personal accounts.' },
  },
  settings: {
    href: '/admin/settings',
    label: { de: 'Website', en: 'Website' },
    title: { de: 'Website-Einstellungen', en: 'Site settings' },
    description: { de: 'Sprachen, E-Mail und Dienste an einem Ort konfigurieren.', en: 'Configure languages, email and services in one place.' },
  },
  legal: {
    href: '/admin/legal/impressum',
    label: { de: 'Rechtliche Seiten', en: 'Legal pages' },
    description: { de: 'Impressum und Datenschutz bearbeiten, prüfen und veröffentlichen.', en: 'Edit, review and publish the imprint and privacy notice.' },
  },
  access: {
    href: '/admin/anonymous-browsing',
    label: { de: 'Zugriff', en: 'Access' },
    title: { de: 'Anonymer Zugriff', en: 'Anonymous access' },
    description: { de: 'Öffentliches Lesen und die zugehörigen Anfragegrenzen konfigurieren.', en: 'Configure public reading and its request limits.' },
  },
};

export function isAdminWorkspacePath(pathname: string): boolean {
  return adminSections.some(section => adminSectionDetails[section].href === pathname)
    || /^\/admin\/legal\/(impressum|datenschutz)(_en)?$/.test(pathname);
}
