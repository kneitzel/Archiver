# Archiver · Prüfbewertung

[Benutzerhandbuch](USER_GUIDE.md) · [Betrieb und Fehlerbehebung](OPERATIONS.md) · [Entwicklung](DEVELOPMENT.md) · [Spezifikation](SPECIFICATION.md) · [Übersicht](README.md)

Die Kennungen verbinden das erwartete Verhalten mit den zugehörigen Prüfungen.

## Inhalt

[Bewertungen](#assessments) · [Nachweise je Regel](#verification-by-rule)

- [Archivfenster und Erfassung](#start)
- [Ordnergrenzen und Sichtbarkeit](#rules)
- [Import und SingleFile](#import)
- [Identität, Tags und Dateiaktionen](#identity)
- [Papierkorb und Wiederanlauf](#trash)
- [Suche, Filter und Anzeigeprofile](#search)
- [Lesen und Navigieren](#reading)
- [Text, HTML und Anhänge](#preview)
- [Lokale Mailkonten und Serverabgleich](#mail)
- [Aufbewahrung und Serverlöschung](#retention)
- [Designer und Buildinformationen](#preview-tools)

## Assessments

Stand der fachlichen Bewertung vom Dezember 2026. **Complete** bezeichnet den im angegebenen Umfang belegten Fall. **Partial** kennzeichnet eine offene Teilprüfung. Die Tabellen am Ende zeigen die Zuordnung zu Code und Prüfschritten.

### Start

**Archivfenster und Erfassung** · [Regeln](SPECIFICATION.md#start) · [Code und Tests](#archivfenster-und-erfassung)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| OPEN-01/A | Complete | Dateien sind sichtbar und es entsteht kein `archiver.sqlite`. | [LocalArchiveTest.java](../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L151) | — |
| OPEN-02/A | Complete | Die Vorschau lässt sich lesen. Die provisorische Zeile sperrt die Tag-Bearbeitung. | [ArchivePriorityTest.java](../src/test/java/de/neitzel/archiver/ui/ArchivePriorityTest.java#L61) | — |
| OPEN-03/A | Complete | Der erneute Zugriff über die Historie kennt den Öffnungsmodus. | [UserSettingsTest.java](../src/test/java/de/neitzel/archiver/ui/UserSettingsTest.java#L57) | — |
| OPEN-04/A | Complete | Die vorhandenen Daten werden bei der Ablehnung nicht überschrieben. | [LocalArchiveTest.java](../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L186) | — |

### Rules

**Ordnergrenzen und Sichtbarkeit** · [Regeln](SPECIFICATION.md#rules) · [Code und Tests](#ordnergrenzen-und-sichtbarkeit)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| FOLDER-01/A | Complete | Die EML-Grenze bleibt wirksam. Vorhandene Verstöße bleiben sichtbar. | [LocalArchiveTest.java](../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L67) | — |
| FOLDER-02/A | Complete | Die sichtbare Auswahl schrumpft, die Katalogeinträge bleiben erhalten. | [HiddenFilesTest.java](../src/test/java/de/neitzel/archiver/ui/HiddenFilesTest.java#L45) | — |

### Import

**Import und SingleFile** · [Regeln](SPECIFICATION.md#import) · [Code und Tests](#import-und-singlefile)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| IMPORT-01/A | Complete | Der Name wird am endgültigen Ort vorgeschlagen. Ungültige Änderungen werden bei der Ablage abgewiesen. | [DocumentWorkflowTest.java](../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L166) | — |
| IMPORT-02/A | Complete | Der Entwurf kann nach Behebung des Fehlers erneut verwendet werden. | [ImportDialogIT.java](../src/test/java/de/neitzel/archiver/ui/ImportDialogIT.java#L133) | — |
| IMPORT-03/A | Complete | Die Anwendung öffnet das gemeinsame Importformular für die HTML-Datei. | [ImportDialogIT.java](../src/test/java/de/neitzel/archiver/ui/ImportDialogIT.java#L233) | — |

### Identity

**Identität, Tags und Dateiaktionen** · [Regeln](SPECIFICATION.md#identity) · [Code und Tests](#identität-tags-und-dateiaktionen)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| ENTRY-01/A | Complete | Die Verschiebung bewahrt die Identität. Die Kopie erhält eine eigene Zuordnung. | [DocumentWorkflowTest.java](../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L30) | — |
| ENTRY-02/A | Complete | Die frühere Zuordnung wartet auf eine ausdrückliche Auswahl. | [DocumentWorkflowTest.java](../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L70) | — |
| ENTRY-03/A | Complete | Auch die erste Datei bleibt am Ausgangsort. | [ArchiveFilesTest.java](../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L154) | — |
| ENTRY-04/A | Complete | Die Änderung lässt sich anschließend aus dem Archiv lesen. | [ArchivePriorityTest.java](../src/test/java/de/neitzel/archiver/ui/ArchivePriorityTest.java#L271) | — |
| ENTRY-05/A | Complete | Einzeldateiaktionen sind gesperrt. Die Anzeige nennt die Anzahl der markierten Zeilen. | [FolderContentsSelectionTest.java](../src/test/java/de/neitzel/archiver/ui/FolderContentsSelectionTest.java#L68) | — |
| ENTRY-06/A | Complete | Datei, Pfad, Katalog und bisheriger Suchtreffer bleiben im geprüften Fehlerfall konsistent. | [ArchiveFilesTest.java](../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L179) | — |

### Trash

**Papierkorb und Wiederanlauf** · [Regeln](SPECIFICATION.md#trash) · [Code und Tests](#papierkorb-und-wiederanlauf)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| TRASH-01/A | Complete | Dokumente bleiben getrennt. Die normale Suche schließt sie aus, die erweiterte Suche kann sie finden. | [TrashStoreTest.java](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L48) | — |
| TRASH-02/A | Complete | Vorhandene Dateien bleiben erhalten. Ein freies Ziel nimmt auch leere Unterordner auf. | [TrashStoreTest.java](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L96) | — |
| TRASH-03/A | Complete | Der Fehler bleibt sichtbar und die Wiederholung erzeugt keine doppelten Operationen. | [TrashStoreTest.java](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L221) | — |
| TRASH-04/A | Complete | Ein beschreibbarer Neustart kann den Übergang zu Ende führen. | [TrashStoreTest.java](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L166) | — |

### Search

**Suche, Filter und Anzeigeprofile** · [Regeln](SPECIFICATION.md#search) · [Code und Tests](#suche-filter-und-anzeigeprofile)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| FIND-01/A | Complete | Die EPUB-Fundstelle verweist auf einen Absatz. Das PDF meldet die eingeschränkte Lesbarkeit. | [ReadingAndSearchTest.java](../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L42) | — |
| FIND-02/A | Complete | Es gehört zum Archiv. Schreibgeschütztes Öffnen erlaubt keine bleibende Profiländerung. | [FolderViewControlsTest.java](../src/test/java/de/neitzel/archiver/ui/FolderViewControlsTest.java#L201) | — |
| FIND-03/A | Complete | Nur der letzte Zähler vor der Endung erhält die numerische Ordnung. | [FileNameOrderTest.java](../src/test/java/de/neitzel/archiver/ui/FileNameOrderTest.java#L36) | — |

### Reading

**Lesen und Navigieren** · [Regeln](SPECIFICATION.md#reading) · [Code und Tests](#lesen-und-navigieren)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| READ-01/A | Complete | Beim erneuten beschreibbaren Öffnen derselben Fassung gewinnt die neuere lokale Position. | [ReadingAndSearchTest.java](../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L219) | — |
| READ-02/A | Complete | Es wird keine beliebige Fundstelle als eindeutig übernommen. | [ReadingAndSearchTest.java](../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L180) | — |
| READ-03/A | Complete | Die Größeneinstellung bleibt für denselben Inhalt abrufbar. | [ScanAndScaleTest.java](../src/test/java/de/neitzel/archiver/core/ScanAndScaleTest.java#L137) | — |

### Preview

**Text, HTML und Anhänge** · [Regeln](SPECIFICATION.md#preview) · [Code und Tests](#text-html-und-anhänge)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| VIEW-01/A | Complete | Der Viewer startet mit gesperrten externen Bildern. | [DocumentOpeningTest.java](../src/test/java/de/neitzel/archiver/ui/DocumentOpeningTest.java#L187) | — |
| VIEW-02/A | Complete | Der Artikel gelangt in den Suchtext. Verborgener Skripttext bleibt außen vor und die Datei unverändert. | [DocumentContentHtmlTest.java](../src/test/java/de/neitzel/archiver/document/DocumentContentHtmlTest.java#L37) | — |
| VIEW-03/A | Complete | Ungültige Bytefolgen können als Ersetzungen kenntlich werden. | [TextPreviewTest.java](../src/test/java/de/neitzel/archiver/document/TextPreviewTest.java#L42) | — |
| VIEW-04/A | Complete | Der extrahierte Inhalt liegt separat vor. Die EML bleibt unverändert. | [MessageReaderTest.java](../src/test/java/de/neitzel/archiver/archive/MessageReaderTest.java#L28) | — |
| VIEW-05/A | Complete | Die Freigabe gilt nur für den gewählten Tab und endet mit ihm. | [DocumentOpeningTest.java](../src/test/java/de/neitzel/archiver/ui/DocumentOpeningTest.java#L340) | — |

### Mail

**Lokale Mailkonten und Serverabgleich** · [Regeln](SPECIFICATION.md#mail) · [Code und Tests](#lokale-mailkonten-und-serverabgleich)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| MAIL-01/A | Complete | Beide lassen sich lokal nutzen. Überlappende Kontowurzeln werden abgelehnt. | [MailAccountsTest.java](../src/test/java/de/neitzel/archiver/archive/MailAccountsTest.java#L29) | — |
| MAIL-02/A | Complete | Der erste Download bleibt durchsuchbar. Die unvollständige EML wird nicht veröffentlicht. | [ImapImportTest.java](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L150) | — |
| MAIL-03/A | Complete | Die Bindung verhindert das gemeinsame Verschieben oder Löschen. | [ArchiveFilesTest.java](../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L105) | — |
| MAIL-04/A | Complete | Das Konto verschwindet vorübergehend aus der Liste und behält sein Profil. | [MailFileActionsTest.java](../src/test/java/de/neitzel/archiver/archive/MailFileActionsTest.java#L24) | — |
| MAIL-05/A | Complete | Die Schaltflächen erlauben den Löschlauf erst nach der Freigabe. | [MailControlsTest.java](../src/test/java/de/neitzel/archiver/ui/MailControlsTest.java#L62) | — |

### Retention

**Aufbewahrung und Serverlöschung** · [Regeln](SPECIFICATION.md#retention) · [Code und Tests](#aufbewahrung-und-serverlöschung)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| KEEP-01/A | Complete | Ein Löschversuch ohne neue Freigabe scheitert. | [ImapImportTest.java](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L51) | — |
| KEEP-02/A | Complete | Die IMAP-Nachricht bleibt erhalten. | [ImapImportTest.java](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L255) | — |
| KEEP-03/A | Complete | Die betroffenen Nachrichten werden nicht pauschal gelöscht. | [ImapImportTest.java](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L291) | — |
| KEEP-04/A | Complete | Der nächste Abgleich kann den aktualisierten Zustand verarbeiten und lokale Kopien beibehalten. | [JmapImportTest.java](../src/test/java/de/neitzel/archiver/archive/JmapImportTest.java#L398) | — |
| KEEP-05/A | Complete | Die bisherige Serverfreigabe darf am neuen Ort nicht ungeprüft weitergelten. | [ImapImportTest.java](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L874) | — |

### Preview-tools

**Designer und Buildinformationen** · [Regeln](SPECIFICATION.md#preview-tools) · [Code und Tests](#designer-und-buildinformationen)

| Fall | Status | Ergebnis | Beleg | Offen |
| --- | --- | --- | --- | --- |
| TOOLS-01/A | Complete | Die Übernahme ändert den gebundenen Entwurf. Beim Schließen wird das temporäre Beispiel entfernt. | [ImportExamplesTest.java](../src/designer/test/java/de/neitzel/archiver/ui/ImportExamplesTest.java#L24) | — |
| TOOLS-02/A | Complete | Tag-Quellen und Viewer werden beim Schließen freigegeben. | [SavedDocumentsTest.java](../src/designer/test/java/de/neitzel/archiver/preview/SavedDocumentsTest.java#L22) | — |
| TOOLS-03/A | Complete | Lizenztext und gruppierte Projektmodule können angezeigt werden. | [ArchiveWindowsTest.java](../src/test/java/de/neitzel/archiver/ui/ArchiveWindowsTest.java#L58) | — |

## Verification by rule

### Archivfenster und Erfassung

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| OPEN-01 | [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L417) | **Belegt** · [LocalArchiveTest](../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L151) · Die Prüfung vergleicht auch die Bytes eines vorhandenen Katalogs. |
| OPEN-02 | [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L882), [ArchiveBrowser](../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java#L1850) | **Belegt** · [ArchivePriorityTest](../src/test/java/de/neitzel/archiver/ui/ArchivePriorityTest.java#L61) · Der Test hält den Scan gezielt an und überprüft das spätere Freischalten. |
| OPEN-03 | [UserSettings](../src/main/java/de/neitzel/archiver/ui/UserSettings.java#L156) | **Belegt** · [UserSettingsTest](../src/test/java/de/neitzel/archiver/ui/UserSettingsTest.java#L57), [ArchiveWindowsTest](../src/test/java/de/neitzel/archiver/ui/ArchiveWindowsTest.java#L117) · Die Einstellungen werden erneut eingelesen. Ein Fenstertest prüft das Schließen. |
| OPEN-04 | [ArchiveCatalog](../src/main/java/de/neitzel/archiver/core/ArchiveCatalog.java#L116), [FolderRules](../src/main/java/de/neitzel/archiver/core/FolderRules.java#L88) | **Belegt** · [LocalArchiveTest](../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L186) · Die Prüfung liest die Ausgangsdaten nach dem Fehler zurück. |

Die Fensterprüfungen decken den JavaFX-Ablauf ab. Startersymbole, Dateizuordnung und Systemmenüs müssen zusätzlich im jeweiligen Desktop-Image geprüft werden.

### Ordnergrenzen und Sichtbarkeit

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| FOLDER-01 | [FolderRules](../src/main/java/de/neitzel/archiver/core/FolderRules.java#L148) | **Belegt** · [LocalArchiveTest](../src/test/java/de/neitzel/archiver/core/LocalArchiveTest.java#L67) · Der Test kombiniert mehrere Ebenen mit Rücksetzungen. |
| FOLDER-02 | [HiddenFiles](../src/main/java/de/neitzel/archiver/ui/HiddenFiles.java) | **Belegt** · [HiddenFilesTest](../src/test/java/de/neitzel/archiver/ui/HiddenFilesTest.java#L45) · Verglichen werden gefilterte Ansicht und vollständiger Bestand. |

Ein Sichtbarkeitsfilter ist keine Zugriffskontrolle. Sichere private Dateien genauso wie den übrigen Bestand.

### Import und SingleFile

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| IMPORT-01 | [NamingRules](../src/main/java/de/neitzel/archiver/core/NamingRules.java#L99), [Placement](../src/main/java/de/neitzel/archiver/core/Placement.java#L36) | **Belegt** · [DocumentWorkflowTest](../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L166) · Der Test ändert die Voraussetzungen zwischen Vorschlag und Ablage. |
| IMPORT-02 | [ImportDialog](../src/main/java/de/neitzel/archiver/ui/ImportDialog.java#L194) | **Belegt** · [ImportDialogIT](../src/test/java/de/neitzel/archiver/ui/ImportDialogIT.java#L133) · Die Prüfung erzeugt einen Fehler und kontrolliert den erhaltenen Entwurf sowie den zweiten Versuch. |
| IMPORT-03 | [ArchiveBrowser](../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java), [ImportDialog](../src/main/java/de/neitzel/archiver/ui/ImportDialog.java) | **Belegt** · [ImportDialogIT](../src/test/java/de/neitzel/archiver/ui/ImportDialogIT.java#L233) · Der Integrationstest verwendet den Aufruf aus dem Archivfenster. |

Die Failsafe-Prüfungen laufen erst mit `./mvnw verify`. Eine Prüfung des aufrufenden Browsers oder seines Exportformats ist darin nicht enthalten.

### Identität, Tags und Dateiaktionen

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| ENTRY-01 | [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1203), [DocumentIdentity](../src/main/java/de/neitzel/archiver/core/DocumentIdentity.java) | **Belegt** · [DocumentWorkflowTest](../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L30) · IDs und Metadaten werden vor und nach den Aktionen verglichen. |
| ENTRY-02 | [DocumentIdentity](../src/main/java/de/neitzel/archiver/core/DocumentIdentity.java) | **Belegt** · [DocumentWorkflowTest](../src/test/java/de/neitzel/archiver/core/DocumentWorkflowTest.java#L70) · Eine nicht gewählte Kopie bleibt ohne die früheren Tags. |
| ENTRY-03 | [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1219), [ArchiveFiles](../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java) | **Belegt** · [ArchiveFilesTest](../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L154) · Der Test prüft die Quelle und den freien Zielpfad. |
| ENTRY-04 | [ArchiveBrowser](../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java#L1850), [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1316) | **Belegt** · [ArchivePriorityTest](../src/test/java/de/neitzel/archiver/ui/ArchivePriorityTest.java#L271) · Der Test öffnet die Eingabe in der Liste und liest die gespeicherten Werte zurück. |
| ENTRY-05 | [FolderContents](../src/main/java/de/neitzel/archiver/ui/FolderContents.java) | **Belegt** · [FolderContentsSelectionTest](../src/test/java/de/neitzel/archiver/ui/FolderContentsSelectionTest.java#L68) · Die Prüfung berücksichtigt auch eine erhaltene Auswahl außerhalb der aktuellen Seite. |
| ENTRY-06 | [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1203), [ArchiveFiles](../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java) | **Belegt** · [ArchiveFilesTest](../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L179) · Ein Datenbanktrigger erzwingt den Fehler vor dem Vergleich der drei Sichten. |

Die geprüfte Rückabwicklung bei einem Indexfehler belegt keinen Schutz vor beliebigen Datenträgerausfällen.

### Papierkorb und Wiederanlauf

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| TRASH-01 | [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L150), [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L185) | **Belegt** · [TrashStoreTest](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L48) · Die Prüfung umfasst ursprüngliche Pfade, Tags, Leseposition und Suchtreffer. |
| TRASH-02 | [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L274) | **Belegt** · [TrashStoreTest](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L96) · Der Test berücksichtigt den vollständigen Teilbaum. |
| TRASH-03 | [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L333), [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L376) | **Belegt** · [TrashStoreTest](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L221) · Eine simulierte Störung prüft Fehlerzustand und erneuten Versuch. |
| TRASH-04 | [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L376) | **Belegt** · [TrashStoreTest](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L166), [TrashStoreTest](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L195) · Die Tests decken unterbrochene Verschiebung, Wiederherstellung und endgültiges Löschen ab. |

Die Tests erzeugen unterbrochene Operationen vor und nach dem Umbenennen. Eine defekte Archivdatenbank erfordert eine unabhängige Sicherung.

### Suche, Filter und Anzeigeprofile

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| FIND-01 | [DocumentContent](../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L108), [DocumentIndex](../src/main/java/de/neitzel/archiver/core/DocumentIndex.java#L203) | **Belegt** · [ReadingAndSearchTest](../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L42) · Die Prüfung vergleicht Absatznummer und Volltextstatus. |
| FIND-02 | [FolderViewSettings](../src/main/java/de/neitzel/archiver/ui/FolderViewSettings.java#L192), [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L927) | **Belegt** · [FolderViewControlsTest](../src/test/java/de/neitzel/archiver/ui/FolderViewControlsTest.java#L201) · Zwei Einstellungsorte und eine gesperrte Änderung werden verglichen. |
| FIND-03 | [FileNameOrder](../src/main/java/de/neitzel/archiver/ui/FileNameOrder.java#L19) | **Belegt** · [FileNameOrderTest](../src/test/java/de/neitzel/archiver/ui/FileNameOrderTest.java#L36) · Geprüft sind auch führende Nullen. |

Die Prüfungen verwenden kleine Dokumente mit definiertem Inhalt. Sie treffen keine Aussage über Laufzeit oder Speicherbedarf sehr großer Archive.

### Lesen und Navigieren

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| READ-01 | [ReadingProgress](../src/main/java/de/neitzel/archiver/core/ReadingProgress.java#L111) | **Belegt** · [ReadingAndSearchTest](../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L219) · Der Test vergleicht den wiederhergestellten Anker. |
| READ-02 | [ReadingProgress](../src/main/java/de/neitzel/archiver/core/ReadingProgress.java#L172) | **Belegt** · [ReadingAndSearchTest](../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L180) · Die Suche nach einem Anker liefert im mehrdeutigen Fall keine Zuordnung. |
| READ-03 | [ViewScale](../src/main/java/de/neitzel/archiver/core/ViewScale.java#L56) | **Belegt** · [ScanAndScaleTest](../src/test/java/de/neitzel/archiver/core/ScanAndScaleTest.java#L137) · Verglichen werden die Größen nach Umbenennen und Inhaltsänderung. |

Gezielte Tests für Bildschirmauflösung und Kapitelwechsel ergänzen die Prüfung der gespeicherten Werte. Prüfe bei Darstellungsfehlern zusätzlich den externen Betrachter mit derselben Datei.

### Text, HTML und Anhänge

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| VIEW-01 | [DocumentViews](../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L294) | **Belegt** · [DocumentOpeningTest](../src/test/java/de/neitzel/archiver/ui/DocumentOpeningTest.java#L187) · Die Prüfung liest den Freigabestatus des Viewers aus. |
| VIEW-02 | [DocumentContent](../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L263) | **Belegt** · [DocumentContentHtmlTest](../src/test/java/de/neitzel/archiver/document/DocumentContentHtmlTest.java#L37) · Suchtext und ursprüngliche Datei werden verglichen. |
| VIEW-03 | [PlainText](../src/main/java/de/neitzel/archiver/document/PlainText.java#L51) | **Belegt** · [TextPreviewTest](../src/test/java/de/neitzel/archiver/document/TextPreviewTest.java#L42) · Die Prüfung erzwingt UTF-8 bei anders kodierten Bytes. |
| VIEW-04 | [MessageReader](../src/main/java/de/neitzel/archiver/archive/MessageReader.java#L252), [DocumentViews](../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L451) | **Belegt** · [MessageReaderTest](../src/test/java/de/neitzel/archiver/archive/MessageReaderTest.java#L28) · Die Prüfung vergleicht Anhang und Ursprungsdatei. |
| VIEW-05 | [DocumentViews](../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L294), [HtmlMediaButton](../src/main/java/de/neitzel/archiver/ui/HtmlMediaButton.java) | **Belegt** · [DocumentOpeningTest](../src/test/java/de/neitzel/archiver/ui/DocumentOpeningTest.java#L337) (fd6f833, macOS ARM64, JavaFX 27.0.1.1, Glass Headless) · Der lokale Bildserver erhielt vor der Freigabe keine Anfrage, danach nur A. Nach dem Schließen brauchte A eine neue Freigabe. B blieb gesperrt. |

Der initiale Zustand der HTML-Ansicht ist automatisiert überprüft. Die Freigabe externer Medien lässt sich mit dem [lokalen Designer-Beispiel](../README.md#dokument-tabs-im-intellij-designer-prüfen) getrennt prüfen.

### Lokale Mailkonten und Serverabgleich

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| MAIL-01 | [MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java), [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L946) | **Belegt** · [MailAccountsTest](../src/test/java/de/neitzel/archiver/archive/MailAccountsTest.java#L29) · Die Prüfung nutzt eine neue und eine vorhandene Struktur. |
| MAIL-02 | [ImapImport](../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L471) | **Belegt** · [ImapImportTest](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L150) · Der Folgelauf nutzt bereits gesicherte Daten. |
| MAIL-03 | [ArchiveFiles](../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java#L62), [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L185) | **Belegt** · [ArchiveFilesTest](../src/test/java/de/neitzel/archiver/core/ArchiveFilesTest.java#L105), [TrashStoreTest](../src/test/java/de/neitzel/archiver/core/TrashStoreTest.java#L118) · Die Tests vergleichen Dateien und übergeordnete Ordner. |
| MAIL-04 | [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L274), [ArchiveDatabase](../src/main/java/de/neitzel/archiver/archive/ArchiveDatabase.java) | **Belegt** · [MailFileActionsTest](../src/test/java/de/neitzel/archiver/archive/MailFileActionsTest.java#L24) · Der Test prüft auch die Bereinigung bei endgültiger Löschung. |
| MAIL-05 | [MailControls](../src/main/java/de/neitzel/archiver/ui/MailControls.java), [MailAccountModel](../src/main/java/de/neitzel/archiver/ui/MailAccountModel.java) | **Belegt** · [MailControlsTest](../src/test/java/de/neitzel/archiver/ui/MailControlsTest.java#L62) · Die Prüfung vergleicht die verfügbaren Aktionen nach jedem Zustandswechsel. |

Die IMAP-Fixture und der JMAP-Testclient ersetzen kein Produktivkonto. Zugangsdaten, Serverrichtlinien und Systemschlüsselbund müssen vor Ort geprüft werden.

### Aufbewahrung und Serverlöschung

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| KEEP-01 | [MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L231), [MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L286) | **Belegt** · [ImapImportTest](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L51) · Der Test überwacht die serverseitig entfernten UIDs. |
| KEEP-02 | [ImapImport](../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L667) | **Belegt** · [ImapImportTest](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L255) · Ein Vergleich nur nach Dateiattributen würde diesen Fall übersehen. |
| KEEP-03 | [ImapImport](../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L597) | **Belegt** · [ImapImportTest](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L291) · Beide Abweichungen werden separat provoziert. |
| KEEP-04 | [JmapImport](../src/main/java/de/neitzel/archiver/archive/JmapImport.java#L354) | **Belegt** · [JmapImportTest](../src/test/java/de/neitzel/archiver/archive/JmapImportTest.java#L398) · Der Test berücksichtigt mehrere Seiten von Änderungen. |
| KEEP-05 | [MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L200), [MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L473) | **Belegt** · [ImapImportTest](../src/test/java/de/neitzel/archiver/archive/ImapImportTest.java#L874), [JmapImportTest](../src/test/java/de/neitzel/archiver/archive/JmapImportTest.java#L481) (fd6f833, macOS 27.2.1 ARM64, JDK 25) · Nach dem Umzug verweigerten beide Konten die Löschung. Die Freigabe erlosch, Servernachrichten und lokale EML-Dateien blieben unverändert. Ohne Umzug löschte jedes Konto genau eine Testnachricht. |

Teste Löschverhalten ausschließlich mit entbehrlichen Nachrichten und einem isolierten Testkonto. Die nachfolgenden Prüfungen simulieren Gegenstellen.

### Designer und Buildinformationen

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| TOOLS-01 | [ImportExamples](../src/designer/java/de/neitzel/archiver/ui/ImportExamples.java) | **Belegt** · [ImportExamplesTest](../src/designer/test/java/de/neitzel/archiver/ui/ImportExamplesTest.java#L24) · Die Prüfung vergleicht den neuen Namen und das entfernte Verzeichnis. |
| TOOLS-02 | [SavedDocuments](../src/designer/java/de/neitzel/archiver/preview/SavedDocuments.java) | **Belegt** · [SavedDocumentsTest](../src/designer/test/java/de/neitzel/archiver/preview/SavedDocumentsTest.java#L22) · Der Test prüft die Bindung und den geschlossenen Viewer. |
| TOOLS-03 | [AboutDialog](../src/main/java/de/neitzel/archiver/ui/AboutDialog.java), [ProjectCredits](../src/main/java/de/neitzel/archiver/ui/ProjectCredits.java) | **Belegt** · [ArchiveWindowsTest](../src/test/java/de/neitzel/archiver/ui/ArchiveWindowsTest.java#L58) · Die Prüfung vergleicht unter anderem Text und Modulreihenfolge. |

Die Provider-Prüfungen laufen mit dem Maven-Profil `designer-preview`. Sie prüfen die Testdaten und Bindungen unabhängig von der installierten IntelliJ-Erweiterung.
