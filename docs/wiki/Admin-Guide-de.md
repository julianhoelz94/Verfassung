# Administration und Einrichtung

**Erforderlich: Administrator.** Öffnen Sie **Admin**. Über die Navigationsleiste wechseln Sie zwischen Übersicht, Benutzern, Dienst-Tokens, Website, rechtlichen Seiten und Zugriff. Die Einstellungssuche führt Sie direkt zum jeweiligen Eingabefeld. Bei ungespeicherten Änderungen öffnen sich Links zu einem anderen Administrationsbereich in einem neuen Tab. Ihr Entwurf bleibt im ursprünglichen Tab geöffnet.

| Aufgabe | Einstieg | Abschluss |
| --- | --- | --- |
| Einladen oder Rollen ändern | **Benutzer** | Rollen speichern und bei Bedarf Sitzungen widerrufen. |
| Zugangsdaten für die Automatisierung verwalten | **Dienst-Tokens** | Token erstellen, austauschen oder widerrufen. |
| Mail und Registrierung einrichten | **Website-Einstellungen** | Testmail senden, dann Registrierung aktivieren. |
| Sprachen festlegen | **Website-Einstellungen** | Verfügbare Sprachen und Vorgabe speichern. |
| Besucherzugriff ändern | **Anonymes Lesen** | Richtlinie und Limits mit frischer MFA speichern. |
| Verfassung erstellen oder ihre Gliederung verwalten | **Verfassungen** | Vorschau vor der Texteingabe prüfen. |
| Inhalte importieren | **Import** | Vorbereitete Verfassungsdatei hochladen, Inhalte prüfen und anschließend getrennt veröffentlichen. |
| Betreiber-/Datenschutztexte veröffentlichen | **Rechtliche Seiten** | Speichern, gespeicherte Vorschau prüfen, dann veröffentlichen. |

![Nach Aufgaben gruppierte Administrationsübersicht](https://raw.githubusercontent.com/wiki/julianhoelz94/Verfassung/media/admin-overview-de.png)
*Wählen Sie zuerst die Aufgabe, dann den Arbeitsbereich.*

![Import mit Strukturwahl vor dem Hochladen](https://raw.githubusercontent.com/wiki/julianhoelz94/Verfassung/media/admin-import-de.png)
*Zuerst das Ziel wählen, dann hochladen. „Stattdessen JSON einfügen“ öffnet die erweiterte Eingabe.*

Das Kontomenü gruppiert die Ziele zum Entdecken, zur Redaktion und zur Administration. Öffnen Sie eine Gruppe, um ihre Links zu sehen; die Gruppe des aktuellen Arbeitsbereichs ist bereits geöffnet. Konto und Abmeldung bleiben direkt erreichbar.

Unter **Benutzer** finden Sie das Konto über die E-Mail-Adresse und öffnen es, um Rollen oder Zugang zu verwalten. Einladungen und **Rollen bearbeiten** bieten beschriftete Kontrollkästchen mit kurzen Erläuterungen zu jeder Rolle. Bei neuen Einladungen ist **Leser** vorausgewählt; wählen Sie die benötigten Rollen aus. Speichern Sie Rollenänderungen mit **Rollen aktualisieren** oder verwerfen Sie die Auswahl mit **Abbrechen**. Öffnen Sie **Dienst-Tokens**, um Zugangsdaten für die Automatisierung zu verwalten.

## Vorschau der Verfassungsstruktur

Neue Verfassungen, bestehende Verfassungseinstellungen und Importvorschläge verwenden dieselben Reiter **Angaben / Struktur / Dokumente / Prüfung / Verlauf**. **Übersicht** schaltet die linke Gliederung über das bekannte Symbol der Leseansicht um. Auf breiten Bildschirmen stehen die gewählte Ebene und die Leservorschau nebeneinander; auf schmalen untereinander. Die bisherigen Prüfungen vor dem Speichern oder Bestätigen bleiben erhalten. Beim Reiterwechsel oder Ausblenden der Übersicht bleiben Eingaben und begonnene Dokumentuploads verfügbar. Vorhandene Verfassungen stehen auf der Seite zum Anlegen unter Angaben.

Unter **Verfassungen** erstellen Sie eine Verfassung über **Angaben → Struktur → Prüfen und erstellen**. Die **Vorschau des Lesers** zeigt die Darstellung der konfigurierten Einheiten. Bewegen Sie den Zeiger über eine Einheit, fokussieren Sie sie mit der Tastatur oder tippen Sie darauf, um Struktur, Anzeigeeinstellungen und Bearbeitungsrechte zu prüfen. Mit Escape oder einem Tippen außerhalb schließen Sie die Erläuterung.

Aufeinanderfolgende Satzeinheiten mit Fließtextdarstellung werden verbunden. Nicht nummerierter übergeordneter Text zwischen Einheiten beginnt einen eigenen Absatz. Mitgelieferte Quellenbeispiele behalten ihre ursprüngliche Reihenfolge.

Wurde die Bestätigung einer Importstruktur unterbrochen, wählen Sie beim selben Vorschlag **Bestätigung fortsetzen**. Die geprüfte Revision bleibt währenddessen festgeschrieben; Anzeigeeinstellungen und Änderungswünsche können nicht bearbeitet werden. Läuft noch ein anderer Versuch, laden Sie die Seite neu oder versuchen es nach zwei Minuten erneut. Die Wiederaufnahme verwendet dieselbe angelegte Verfassung und geprüfte Gliederung. Sie bestätigt keine neuere Client-Revision und veröffentlicht noch keinen importierten Text.

Die gemeinsame Strukturansicht bietet fünf anpassbare Vorlagen nach Deutschland, Frankreich, Indien, Südafrika und Spanien. Wähle unter **Ebenen** eine Art und bearbeite **Darstellung / Struktur / Bearbeitung**. Rechtsklick, **⋯** oder Umschalt+F10 öffnen das Ebenenmenü: Unterebene hinzufügen, zwischen dem benannten Eltern-Kind-Paar einfügen, eine vorhandene Art verbinden oder eine oberste Ebene hinzufügen. Orange markierte Arten sind mit keiner obersten Ebene verbunden. Verbinde sie, erlaube sie auf der obersten Ebene oder entferne sie vor dem Speichern.

**Nummern / Kennzeichen** sind unveränderte Textwerte wie `46a` oder `(2a)`. **Überschriften** sind individuelle Titel neben Art-Bezeichnung und Wortlaut. Infopunkte und Hinweise in der Vorschau erklären diese Felder. Der Beispieltext zeigt alle konfigurierten Arten; bei Importen bleibt das Quellbeispiel separat auswählbar.

Vor dem Speichern bestehender Einstellungen ist **Auswirkungen prüfen** erforderlich. **Verlauf** übernimmt vorherige Einstellungen als ungespeicherten Entwurf zur erneuten Prüfung. **Dokumente** bietet den gemeinsamen Upload und die Dokumentauswahl; bei neuen Verfassungen nach deren Erstellung. In der Importfreigabe bleiben Struktur und Bearbeitungsregeln schreibgeschützt. **Änderungen anfordern** gibt Korrekturen an den Importeur zurück. Die Bestätigung erstellt Einstellungen, ohne den vollständigen Text zu importieren oder zu veröffentlichen.

## Erste Einrichtung

Eine Rollenänderung oder Kontosperre widerruft Sitzungen, offene Einrichtungsabfragen und persönliche MCP/OAuth-Zugangsdaten. Die Sperre eines eingeladenen Kontos macht auch die Einladung ungültig. Eine erneute Aktivierung stellt widerrufene Zugangsdaten nicht wieder her. Automatisierungs-Tokens werden weiterhin separat ausgetauscht oder widerrufen.


Neue Installationen bleiben für Besucher und andere Konten gesperrt, bis der in der Bereitstellungsumgebung festgelegte Administrator die Einrichtung abschließt. In Produktion wird HTTPS vor der Passworteingabe vorbereitet. Nach Anmeldung und gegebenenfalls Authenticator-Einrichtung führt die Einrichtungsseite durch Sprachen, Zugriff, Betreiberangaben und E-Mail. Anfangs sind alle unterstützten Website-Sprachen verfügbar.

Die Seite für den Besucherzugriff bietet **Zurück zur Einrichtung**, auch nach dem Speichern der Richtlinie. Tatsächliche Betreiberangaben sowie die erforderlichen deutschen und englischen Rechtstexte müssen geprüft und ausdrücklich veröffentlicht werden. Unter **E-Mail und Selbstregistrierung** deaktiviert **E-Mail später konfigurieren** die SMTP-Eingaben, Testmail und Selbstregistrierung. Speichern Sie diese Auswahl im selben Formular; vorhandene SMTP-Angaben bleiben erhalten. Wenn Sie die Registrierung später anbieten möchten, heben Sie die Auswahl auf, richten den Mailversand ein, aktivieren und speichern ihn und senden vor dem Einschalten der Registrierung eine Testmail. Neue Nutzer müssen ihre E-Mail-Adresse bestätigen. Vor dem Öffnen der Website prüft der Server die Pflichtangaben erneut. Die Prüfung der tatsächlichen Produktions- und Hosting-Angaben aus VER-269 bleibt erforderlich.

Fortschritt und Abschluss liegen dauerhaft in der Identity-Datenbank. Ein Anwendungsupdate startet die Einrichtung nicht erneut. Später bleiben die Einstellungen unter **Admin → Website-Einstellungen** erreichbar. Durch die Bereitstellungsumgebung vorgegebene Werte sind entsprechend gekennzeichnet; Geheimnisse werden nur als eingerichtet oder nicht eingerichtet angezeigt.

Produktionsanleitungen bleiben [[ausstehend|Deployment-Information]], bis CD und ein verifiziertes Verfahren existieren.

## Einstellungen und Veröffentlichung im Detail

<details>
<summary>E-Mail, Rechtstexte, Übersetzung und Besucherlimits</summary>



Unter **Admin** finden Sie **Nutzer**, **Website-Einstellungen**, **Verfassungen** und **Import**. Suchen Sie unter Nutzer nach Konten, laden Sie Personen ein, vergeben Sie Rollen und widerrufen Sie Sitzungen. In den Website-Einstellungen konfigurieren Sie den Mailversand, senden eine Test-E-Mail an eine angegebene Adresse und aktivieren oder deaktivieren die Selbstregistrierung. Bei neuen Installationen sind Mailversand und Selbstregistrierung deaktiviert. Konfigurieren und prüfen Sie den Mailversand, bevor Sie die Registrierung einschalten. Unter Verfassungen erstellen Sie eine Verfassung oder verwalten ihre Gliederung und prüfen die Vorschau, bevor Text erfasst wird. Unter Import wählen Sie eine bestehende Verfassung oder einen neuen Strukturvorschlag und laden die vorbereitete JSON-Datei hoch. „Stattdessen JSON einfügen“ öffnet die erweiterte Texteingabe. Prüfen Sie die Vorschau und die importierten Inhalte. Die Inhalte werden erst nach der Prüfung und einem eigenen Veröffentlichungsschritt öffentlich.

Unter Admin stehen auch die **Rechtlichen Seiten**. Speichern Sie einen privaten Entwurf von Impressum oder Datenschutzerklärung, prüfen Sie seinen Inhalt und veröffentlichen Sie ihn in einem eigenen Schritt. Bestätigen Sie vor dem öffentlichen Start die tatsächlichen Betreiberangaben. Änderungen an rechtlichen Seiten veröffentlichen keinen Verfassungstext.

Die deutschen und englischen Rechtstexte haben getrennte Entwürfe und Veröffentlichungsschritte. Bearbeiten Sie Impressumstext und gemeinsame Angaben zu Name, Anschrift und E-Mail in einem Formular. Wählen Sie einmal **Entwurf speichern**, prüfen Sie die **Vorschau des gespeicherten Entwurfs** und wählen Sie dann **Geprüftes Impressum veröffentlichen**. Jeder Schritt aktualisiert den Text der gewählten Sprache und die gemeinsamen Kontaktdaten zusammen. Der Text der anderen Sprache bleibt unverändert; beide Sprachen verwenden die veröffentlichten Kontaktdaten. Wiederholen Sie diese Angaben nicht im Rechtstext und ersetzen Sie Beispielinhalte vor der Veröffentlichung. Fehlt die englische Veröffentlichung, wird das deutsche Original mit einem Hinweis angezeigt.

Bei Validierungsfehlern werden weder Text noch Kontaktänderungen veröffentlicht. Fehlermeldungen benennen Beispielinhalte, doppelte Kontaktdaten oder einen veralteten Entwurf, der neu geladen werden muss. Nicht gespeicherte Änderungen sind nicht Teil der Veröffentlichung. Prüfen Sie deshalb die gespeicherte Vorschau.

Ein vor dieser Funktion veröffentlichtes Impressum kann die Anschrift noch im Text enthalten. Es bleibt ohne zusätzlich angehängte gemeinsame Kontaktdaten sichtbar. Entfernen Sie die Anschrift aus dem Text und veröffentlichen Sie einen neuen Entwurf, um auf die gemeinsamen Daten umzustellen.

Unter **Admin → Website-Einstellungen → Inhaltsübersetzung** wählen Sie Deaktiviert, Google Translate oder DeepL und hinterlegen den passenden gemeinsamen API-Schlüssel. Beim Anbieterwechsel ist ein Schlüssel für den neuen Anbieter erforderlich. Für Google werden die Zeichen vor jedem Aufruf reserviert; bei 500.000 Zeichen pro UTC-Monat oder innerhalb eines gleitenden Zeitraums von 31 Tagen stoppt der gemeinsame Zugang. Ergebnisse aus dem Cache benötigen keine neue Reservierung. Ein persönlicher Google-Schlüssel wird nicht auf das gemeinsame Kontingent angerechnet. Prüfen Sie die Datenverarbeitung des Anbieters vor der Aktivierung. Ausgangstexte werden erst nach ausdrücklicher Auswahl durch angemeldete Nutzer oder bei aktivierter automatischer Kontoeinstellung übermittelt.

Unter **Anonymes Lesen** kann ein Administrator das Lesen ohne Anmeldung erlauben oder sperren. Legen Sie positive API-Anfragelimits getrennt für jede IP-Adresse und für alle anonymen Besucher zusammen fest, mit einem Zeitfenster in Minuten, Stunden oder Tagen. Zum Speichern ist eine erneute MFA-Prüfung erforderlich. Wenn Sie **Anonymes Lesen erlauben** deaktivieren, sind keine anonymen Anfragen zulässig. Ihre eingetragenen Limits bleiben sichtbar. Aktivieren Sie das Kontrollkästchen wieder, um die Limits weiter zu bearbeiten. Anmeldung und Kontoerstellung bleiben bei gesperrtem anonymem Lesen verfügbar.


</details>

[[Konto|Account-Guide-de]] · [[Redaktion|Editorial-Guide-de]] · [[English|Admin-Guide]]
