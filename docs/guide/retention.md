# Aufbewahrung und Serverlöschung

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=retention.task kind=task audience=user -->
<!-- relates: KEEP-01 KEEP-02 KEEP-03 KEEP-04 KEEP-05 -->

**Nachweise vor einer Serverlöschung prüfen**

1. Belasse es für eine reine Archivierung beim Abruf ohne Löschen. Prüfe vor jeder Freigabe eine unabhängige Sicherung und die geltende Aufbewahrungsfrist.

2. Kontrolliere Konto, Archivort und positive Frist. Prüfe den Bericht des [Prüflaufs](mail.md). Übersprungene Fälle sind ungeklärt. **Serverlöschungen freigeben** autorisiert erst nach Prüfung und Bestätigung den gesonderten Schritt.

3. Nutze **Löschlauf starten** nur mit beabsichtigtem Servereingriff. Die lokale EML soll erhalten bleiben. Entziehe die Freigabe, sobald der Vorgang abgeschlossen ist.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| KEEP-01 | Ein Archiv mit früherer Bindung wird wieder geöffnet. | Ein Löschversuch ohne neue Freigabe scheitert. |
| KEEP-02 | Lokale EML-Bytes wurden bei gleicher Größe und Zeit verändert. | Die IMAP-Nachricht bleibt erhalten. |
| KEEP-03 | Der Server unterstützt nur ein breites EXPUNGE oder die UID-Gültigkeit wechselt. | Die betroffenen Nachrichten werden nicht pauschal gelöscht. |
| KEEP-04 | Nach einer JMAP-Löschung geht die Bestätigung verloren. | Der nächste Abgleich kann den aktualisierten Zustand verarbeiten und lokale Kopien beibehalten. |
| KEEP-05 | Der Archivstandort wechselt nach dem Einrichten eines Kontos. | Die bisherige Serverfreigabe darf am neuen Ort nicht ungeprüft weitergelten. |

## Aufbau
<!-- doc: id=retention.implementation kind=implementation audience=developer -->
<!-- relates: KEEP-01 KEEP-02 KEEP-03 KEEP-04 KEEP-05 -->

[MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L231) wechselt aus dem geprüften Zustand in die freigegebene Phase. [ImapImport](../../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L597) prüft die UID-Zuordnung und verwendet gezieltes Entfernen. [JmapImport](../../src/main/java/de/neitzel/archiver/archive/JmapImport.java#L354) grenzt löschbare Nachrichten anhand von Zustand, Mitgliedschaften und nachgewiesenen Kopien ein. Eine Berechtigung gilt für die aktuelle Sitzung.

## Betrieb und Wiederherstellung
<!-- doc: id=retention.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: KEEP-01 KEEP-02 KEEP-03 KEEP-04 KEEP-05 -->

Bei einem Verbindungsabbruch ist die Bestätigung des Servers möglicherweise verloren. Kontrolliere lokalen Bestand, aktuellen Serverstatus und Bericht vor einem weiteren Lauf. Verzichte bei nicht nachvollziehbaren Änderungen auf Löschungen. Ein aus einer Sicherung zurückgespieltes Archiv darf erst nach erneuter Prüfung und separater Freigabe verwendet werden.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| KEEP-01 | [MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L231), [MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L286) | **Belegt** · [ImapImportTest](../../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L51) · Der Test überwacht die serverseitig entfernten UIDs. |
| KEEP-02 | [ImapImport](../../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L667) | **Belegt** · [ImapImportTest](../../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L255) · Ein Vergleich nur nach Dateiattributen würde diesen Fall übersehen. |
| KEEP-03 | [ImapImport](../../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L597) | **Belegt** · [ImapImportTest](../../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L291) · Beide Abweichungen werden separat provoziert. |
| KEEP-04 | [JmapImport](../../src/main/java/de/neitzel/archiver/archive/JmapImport.java#L354) | **Belegt** · [JmapImportTest](../../src/test/java/de/neitzel/archiver/archive/JmapImportTest.java#L398) · Der Test berücksichtigt mehrere Seiten von Änderungen. |
| KEEP-05 | [MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L200), [MailAccounts](../../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L473) | **Belegt** · [ImapImportTest](../../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L874), [JmapImportTest](../../src/test/java/de/neitzel/archiver/archive/JmapImportTest.java#L481) (fd6f833, macOS 27.2.1 ARM64, JDK 25) · Nach dem Umzug verweigerten beide Konten die Löschung. Die Freigabe erlosch, Servernachrichten und lokale EML-Dateien blieben unverändert. Ohne Umzug löschte jedes Konto genau eine Testnachricht. |

Teste Löschverhalten ausschließlich mit entbehrlichen Nachrichten und einem isolierten Testkonto. Die nachfolgenden Prüfungen simulieren Gegenstellen.
