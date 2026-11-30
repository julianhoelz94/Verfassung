import type { Locale } from './locale';
import { ui, type UiMessage } from './messages';
import { setupMessages } from './setup-messages';
import { swaggerMessages } from './swagger-messages';

export type AdminSetting = {
  path: string;
  target: string;
  label: UiMessage;
  section: UiMessage;
  keywords: string;
};

type Entry = readonly [target: string, label: UiMessage, keywords: string];

function settings(path: string, section: UiMessage, entries: readonly Entry[]): AdminSetting[] {
  return entries.map(([target, label, keywords]) => ({ path, target, label, section, keywords }));
}

const { page: mail } = ui.admin.settings;
const access = '/admin/anonymous-browsing';
const site = '/admin/settings';

// Only display labels, routes and search aliases are indexed. Field values never enter the index.
const index = [
  ...settings(site, setupMessages.general, [
    ['defaultLanguage', setupMessages.fallback, 'locale Sprachen Deutsch English'],
    ['website-languages', setupMessages.languages, 'locale Sprachauswahl Deutsch English'],
  ]),
  ...settings(site, setupMessages.email, [
    ['smtpHost', ui.attrs.adminSettingsPageInputLabelSMTP, 'server hostname'],
    ['smtpPort', ui.attrs.adminSettingsPageInputLabelSMTP2, '587 465'],
    ['smtpUsername', ui.attrs.adminSettingsPageInputLabelSMTP3, 'Anmeldung authentication'],
    ['smtpPassword', ui.adminSettingsDynamic.smtpPassword, 'credential Kennwort'],
    ['smtpAuth', mail.smtpAuthentication, 'Anmeldung'],
    ['smtpStarttls', mail.starttls, 'SMTP encryption Verschlüsselung'],
    ['smtpSsl', mail.implicitTls, 'SMTP SSL encryption Verschlüsselung'],
    ['mailEnabled', mail.enableOutgoingMail, 'mail email Versand'],
    ['mailFrom', ui.attrs.adminSettingsPageInputLabelFrom, 'email sender mail Adresse'],
    ['mailFromName', ui.attrs.adminSettingsPageInputLabelSender, 'email Absender'],
    ['mailPublicBaseUrl', ui.attrs.adminSettingsPageInputLabelPublic, 'email links Domain'],
    ['mailDeferred', setupMessages.deferEmail, 'E-Mail später deferred'],
    ['selfRegistrationEnabled', mail.allowPeopleToRegisterThemselves, 'self-registration signup sign up Registrierung'],
  ]),
  ...settings(site, ui.contentTranslation.title, [
    ['translationProvider', ui.contentTranslation.adminProvider, 'uebersetzung DeepL Google'],
    ['sharedApiKey', ui.contentTranslation.sharedKey, 'uebersetzung DeepL Google translation Schlüssel password'],
  ]),
  ...settings(site, setupMessages.connection, [
    ['connection', setupMessages.connection, 'public URL TLS HTTPS website address Domain Adresse Zertifikat'],
  ]),
  ...settings(site, swaggerMessages.title, [
    ['swaggerEnabled', swaggerMessages.enabled, 'API docs Dokumentation documentation'],
  ]),
  ...settings(access, ui.nav.anonymousBrowsing, [
    ['anonymous-reading', ui.admin.anonymousBrowsing.anonymousbrowsingform.allowAnonymousBrowsing, 'anonymous reading access anonym Zugriff Lesen'],
    ['perIpRequests', ui.accessibility.perIpAddress, 'API calls Anfrage Anfragen Grenzwert request limit rate'],
    ['totalRequests', ui.accessibility.allAnonymousRequests, 'API calls Anfrage Anfragen Grenzwert request limit rate'],
  ]),
  ...settings('/admin/legal/impressum', ui.legal.imprint, [
    ['operator-name', ui.legal.imprintDetails, 'Betreiber Betreiberangaben Kontakt operator details address contact'],
    ['legal-content', ui.legal.editImprint, 'legal notice rechtlich Seitentext'],
  ]),
  ...settings('/admin/legal/datenschutz', ui.legal.privacyNotice, [
    ['legal-content', ui.legal.editPrivacyNotice, 'Datenschutz DSGVO GDPR privacy notice rechtlich'],
  ]),
];

function normalize(text: string) {
  return text.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replaceAll('ß', 'ss');
}

export function findAdminSettings(query: string, locale: Locale): AdminSetting[] {
  const term = normalize(query.trim());
  if (!term) return [];
  const terms = term.split(/\s+/);
  return index.map(item => {
    const labels = normalize(item.label.de + ' ' + item.label.en);
    const description = normalize([item.section.de, item.section.en, item.keywords].join(' '));
    const matches = terms.every(word => (labels + ' ' + description).includes(word));
    const localLabel = normalize(item.label[locale]);
    const rank = localLabel.startsWith(term) ? 3 : labels.includes(term) ? 2 : normalize(item.keywords).includes(term) ? 1 : 0;
    return { item, matches, rank };
  }).filter(result => result.matches).sort((a, b) => b.rank - a.rank).map(result => result.item);
}

export function adminSettingPath(item: AdminSetting, pathname: string) {
  const englishLegal = pathname.startsWith('/admin/legal/') && pathname.endsWith('_en');
  return englishLegal && item.path.startsWith('/admin/legal/') ? item.path + '_en' : item.path;
}

export function settingAtFragment(pathname: string, fragment: string) {
  return index.find(item => adminSettingPath(item, pathname) === pathname && item.target === fragment.slice(1));
}
