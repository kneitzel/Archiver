# Archiver · Handbuch

[Benutzerhandbuch](USER_GUIDE.md) · [Betrieb und Fehlerbehebung](OPERATIONS.md) · [Entwicklung](DEVELOPMENT.md) · [Spezifikation](SPECIFICATION.md) · [Prüfbewertung](VERIFICATION.md)

**Entwicklungsstand 0.1.1-SNAPSHOT · 19. Dezember 2026 · Quellstand `5a766f9`**

Archiver verbindet einen normalen Verzeichnisbaum mit einem lokalen Katalog. Jede Ablage ist ein eigener Archiveintrag. Zwei bytegleiche Rechnungen können unterschiedliche Tags und Lesepositionen haben. Du kannst einen Ordner ohne Konto und ohne Server lesen. Die Serverfunktionen betreffen nur ausdrücklich eingerichtete Mailkonten.

## Aufgaben

1. **Archivfenster und Erfassung** · [Erste Sitzung mit einem Testordner](USER_GUIDE.md#archivfenster-und-erfassung)
2. **Ordnergrenzen und Sichtbarkeit** · [Erlaubte Ablagen von ausgeblendeten Dateien unterscheiden](USER_GUIDE.md#ordnergrenzen-und-sichtbarkeit)
3. **Import und SingleFile** · [Eine Rechnung ablegen, ohne das Original zu ersetzen](USER_GUIDE.md#import-und-singlefile)
4. **Identität, Tags und Dateiaktionen** · [Verschieben, Kopieren und frühere Einträge zuordnen](USER_GUIDE.md#identität-tags-und-dateiaktionen)
5. **Papierkorb und Wiederanlauf** · [Eine Löschung sicher rückgängig machen](USER_GUIDE.md#papierkorb-und-wiederanlauf)
6. **Suche, Filter und Anzeigeprofile** · [Ein Dokument anhand seines Inhalts wiederfinden](USER_GUIDE.md#suche-filter-und-anzeigeprofile)
7. **Lesen und Navigieren** · [Ein Buch an zwei Stellen öffnen und später weiterlesen](USER_GUIDE.md#lesen-und-navigieren)
8. **Text, HTML und Anhänge** · [Eine gespeicherte Webseite oder Nachricht prüfen](USER_GUIDE.md#text-html-und-anhänge)
9. **Lokale Mailkonten und Serverabgleich** · [Einen EML-Bestand einrichten und kontrolliert ergänzen](USER_GUIDE.md#lokale-mailkonten-und-serverabgleich)
10. **Aufbewahrung und Serverlöschung** · [Nachweise vor einer Serverlöschung prüfen](USER_GUIDE.md#aufbewahrung-und-serverlöschung)
11. **Designer und Buildinformationen** · [Eine geänderte Oberfläche mit Beispieldaten prüfen](USER_GUIDE.md#designer-und-buildinformationen)

## Ein erster Durchlauf ohne produktive Daten

1. Lege außerhalb eines echten Archivs einen leeren Testordner und eine Datei `Rechnung-2026-4711.txt` mit dem Wort „Probebetrag“ an. Öffne den Ordner regulär.
2. Importiere die Datei mit dem Tag „Kontrolle“. Warte die Erfassung ab. Suche erst nach dem Wort und dann nach dem Tag. Beide Wege führen zum neuen Eintrag.
3. Verschiebe ihn in einen zuvor angelegten Unterordner, lösche ihn und prüfe die Suche mit und ohne Papierkorb. Stelle ihn an einen freien Ort wieder her.
4. Öffne den Testordner erneut schreibgeschützt. Prüfe, dass du den Beleg mit seinem Tag wiederfindest und keine bleibenden Archivänderungen vornehmen kannst.

## Was gehört wohin?

| Bereich | Inhalt | Beim Umzug |
| --- | --- | --- |
| Archivordner | Originaldateien, Unterordner und lokale `.config`-Regeln | Vollständig einschließlich versteckter Dateien kopieren. |
| `archiver.sqlite` | Relative Pfade, Identitäten, Tags, Lesepositionen, benannte Profile, Mailbindungen, Suchdaten und Papierkorbjournal | Zusammen mit den Dateien sichern. Der Katalog enthält mehr als den neu aufbaubaren Index. |
| `.Trash` | Entfernte Dateien, getrennt nach Vorgang | Mit dem zugehörigen Katalog zusammenhalten. |
| Lokales Benutzerprofil | Zuletzt verwendete Orte, persönliche Ansichten, Größen und lokale Lesepositionen | Bei Bedarf separat sichern. Der alte Pfad kann nach dem Umzug noch in der Historie stehen. |
| Systemschlüsselbund | Zugangsdaten eingerichteter Serverprofile | Zugriff auf dem neuen System gesondert prüfen. |

## Wiederherstellung erproben

Schließe alle Archivfenster und warte laufende Schreibvorgänge ab. Sichere die ganze Wurzel auf einen separaten Datenträger. Öffne eine Kopie zunächst schreibgeschützt. Vergleiche Stichproben aus verschiedenen Ordnern mit ihren Originalen, Tags, Suchtreffern und gelöschten Einträgen. Meldet das Programm offene Papierkorboperationen, folge dem [Wiederanlauf](OPERATIONS.md#papierkorb-und-wiederanlauf) an einer weiteren Arbeitskopie. Lass Serveraktionen bis zum Abschluss der Kontrolle deaktiviert.

## Technische Orientierung

```mermaid
flowchart TD
    Window[ArchiveBrowser] --> Store[LocalArchive]
    Store --> Catalog[ArchiveCatalog]
    Store --> Index[DocumentIndex]
    Store --> Bin[TrashStore]
    Index --> Extract[DocumentContent]
    Catalog --> DB[(archiver.sqlite)]
    Bin --> DB
    Bin --> Files[Originale und .Trash]
    Window --> Reader[DocumentViews]
    Mail[MailAccounts] --> Fetch[IMAP oder JMAP]
    Fetch --> EML[Lokale EML-Dateien]
```

Die Kapitel verbinden Bedienung, aktuelle Regeln, Code und überprüfbare Beispiele. Die [ausführliche Referenz](../README.md) ergänzt Dialogdetails, Tastenkürzel, JSON-Beispiele und das [Bauen und Starten](../README.md#bauen-und-starten). Lokale KI-Ablagevorschläge sind zurückgestellt. Der Altbestand von MailArchive ist keine Quelle für automatische Kontoimporte.

## Nachweise lesen

Die Tabellen **Functional specification** und **Verification by rule** verwenden dieselben stabilen Kennungen. Die Verweise zeigen auf den lokalen Quellstand. Prüfe nach einem Update sowohl Verweise als auch Aussagen. Für reproduzierbare Tests dient `./mvnw test`. Der [Paketbuild](../pom.xml) mit `./mvnw verify` führt zusätzlich die Failsafe-Prüfungen aus. Der Desktop-Start am Zielsystem, fremde Server, Betriebssystem-Schlüsselbunde und eine reale Datensicherung brauchen eigene Prüfungen.
