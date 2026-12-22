# Archiver · Entwicklung

[Benutzerhandbuch](USER_GUIDE.md) · [Betrieb und Fehlerbehebung](OPERATIONS.md) · [Spezifikation](SPECIFICATION.md) · [Prüfbewertung](VERIFICATION.md) · [Übersicht](README.md)

Die Kapitel führen vom fachlichen Ablauf zu den zuständigen Komponenten. Die Prüfbewertung ordnet den Regeln die Tests zu.

## Inhalt

1. [Archivfenster und Erfassung](#archivfenster-und-erfassung)
2. [Ordnergrenzen und Sichtbarkeit](#ordnergrenzen-und-sichtbarkeit)
3. [Import und SingleFile](#import-und-singlefile)
4. [Identität, Tags und Dateiaktionen](#identität-tags-und-dateiaktionen)
5. [Papierkorb und Wiederanlauf](#papierkorb-und-wiederanlauf)
6. [Suche, Filter und Anzeigeprofile](#suche-filter-und-anzeigeprofile)
7. [Lesen und Navigieren](#lesen-und-navigieren)
8. [Text, HTML und Anhänge](#text-html-und-anhänge)
9. [Lokale Mailkonten und Serverabgleich](#lokale-mailkonten-und-serverabgleich)
10. [Aufbewahrung und Serverlöschung](#aufbewahrung-und-serverlöschung)
11. [Designer und Buildinformationen](#designer-und-buildinformationen)

## Archivfenster und Erfassung
<!-- doc: id=start.implementation kind=implementation audience=developer -->
<!-- relates: OPEN-01 OPEN-02 OPEN-03 OPEN-04 -->

[ArchiveBrowser](../src/main/java/de/neitzel/archiver/ui/ArchiveBrowser.java) priorisiert sichtbare Ordner und startet Hintergrundarbeit. [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L467) ermittelt den Bestand und veröffentlicht eine geprüfte Sicht. Die gespeicherten Ordner aus [ArchiveCatalog](../src/main/java/de/neitzel/archiver/core/ArchiveCatalog.java#L304) verkürzen die Wartezeit. Eine Vorschau kann zu einer anderen Dateifassung gehören und erhält erst nach der Prüfung deren Metadaten.

## Ordnergrenzen und Sichtbarkeit
<!-- doc: id=rules.implementation kind=implementation audience=developer -->
<!-- relates: FOLDER-01 FOLDER-02 -->

[FolderRules](../src/main/java/de/neitzel/archiver/core/FolderRules.java#L148) kombiniert die Ausgangsliste mit Zu- und Abgängen. Ein Mail-Teilbaum begrenzt das Ergebnis auf höchstens EML. [Placement](../src/main/java/de/neitzel/archiver/core/Placement.java#L36) liest die Kette vom Stamm zum Ziel. [HiddenFiles](../src/main/java/de/neitzel/archiver/ui/HiddenFiles.java) filtert die Ansicht separat. Die [JSON-Beispiele](../README.md#ordnerregeln) zeigen die Schreibweise und die Bedeutung der Felder.

## Import und SingleFile
<!-- doc: id=import.implementation kind=implementation audience=developer -->
<!-- relates: IMPORT-01 IMPORT-02 IMPORT-03 -->

[NamingRules](../src/main/java/de/neitzel/archiver/core/NamingRules.java#L99) wertet die Regeln in Reihenfolge am Namen ohne Endung aus. [Placement](../src/main/java/de/neitzel/archiver/core/Placement.java#L36) begrenzt das Ziel auf reale Archivordner. [ImportDialog](../src/main/java/de/neitzel/archiver/ui/ImportDialog.java#L194) erzeugt den Hintergrundauftrag. Der endgültige Schreibpfad prüft die Auswahl erneut, da sich Ordner und Belegung zwischen Vorschau und Bestätigung ändern können.

## Identität, Tags und Dateiaktionen
<!-- doc: id=identity.implementation kind=implementation audience=developer -->
<!-- relates: ENTRY-01 ENTRY-02 ENTRY-03 ENTRY-04 ENTRY-05 ENTRY-06 -->

[LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L1316) schreibt Tag-Änderungen für den aktiven Eintrag. Eine automatische Zuordnung setzt eine eindeutige Beziehung voraus. [ArchiveFiles](../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java#L62) berücksichtigt Serverbindungen vor einer Sammelaktion. Bei einer Umbenennung aktualisiert der Index den Namen und erhält den vorhandenen Dokumenttext.

## Papierkorb und Wiederanlauf
<!-- doc: id=trash.implementation kind=implementation audience=developer -->
<!-- relates: TRASH-01 TRASH-02 TRASH-03 TRASH-04 -->

[TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L185) trennt Löschvorgänge über eigene IDs unter `.Trash`. Katalog und Suchdaten bleiben für die Wiederherstellung verfügbar. [TrashStore](../src/main/java/de/neitzel/archiver/core/TrashStore.java#L376) liest das Journal vor dem normalen Betrieb. Gelöschte Mailkonten bleiben ausgeblendet. Nach der Wiederherstellung muss der Abgleich wieder freigegeben werden.

## Suche, Filter und Anzeigeprofile
<!-- doc: id=search.implementation kind=implementation audience=developer -->
<!-- relates: FIND-01 FIND-02 FIND-03 -->

[DocumentContent](../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L108) gewinnt Text, Metadaten und Fundstellen. [DocumentIndex](../src/main/java/de/neitzel/archiver/core/DocumentIndex.java#L140) aktualisiert den abgeleiteten Bestand. [LocalArchive](../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L755) berücksichtigt optional gelöschte Dateien. [FolderViewSettings](../src/main/java/de/neitzel/archiver/ui/FolderViewSettings.java) trennt persönliche Layouts von archivweiten Profilen. [FileNameOrder](../src/main/java/de/neitzel/archiver/ui/FileNameOrder.java#L19) berechnet beim numerischen Sortieren einen Schlüssel für den Zähler am Ende des Namens.

## Lesen und Navigieren
<!-- doc: id=reading.implementation kind=implementation audience=developer -->
<!-- relates: READ-01 READ-02 READ-03 -->

[DocumentViews](../src/main/java/de/neitzel/archiver/ui/DocumentViews.java) erstellt formatabhängige Ansichten. [ReadingTracker](../src/main/java/de/neitzel/archiver/ui/ReadingTracker.java#L40) erfasst bewusste Bewegungen. [ReadingProgress](../src/main/java/de/neitzel/archiver/core/ReadingProgress.java#L111) ordnet Positionen einer Dateifassung zu und prüft bei einer neuen Ausgabe die Textstelle. [ViewScale](../src/main/java/de/neitzel/archiver/core/ViewScale.java#L104) speichert die bewusste Größenwahl unabhängig von der Position. [SlideshowPane](../src/main/java/de/neitzel/archiver/ui/SlideshowPane.java#L78) aktualisiert Bild und Beschriftung.

## Text, HTML und Anhänge
<!-- doc: id=preview.implementation kind=implementation audience=developer -->
<!-- relates: VIEW-01 VIEW-02 VIEW-03 VIEW-04 VIEW-05 -->

[PlainText](../src/main/java/de/neitzel/archiver/document/PlainText.java#L51) dekodiert die begrenzte Vorschau. [DocumentContent](../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L238) liest gespeichertes HTML für die Ansicht, während die Suche eine bereinigte Textdarstellung erhält. [MessageReader](../src/main/java/de/neitzel/archiver/archive/MessageReader.java#L252) bereitet MIME-Teile und Anhänge vor. [DocumentViews](../src/main/java/de/neitzel/archiver/ui/DocumentViews.java#L451) übernimmt den Export in eine separate Datei.

## Lokale Mailkonten und Serverabgleich
<!-- doc: id=mail.implementation kind=implementation audience=developer -->
<!-- relates: MAIL-01 MAIL-02 MAIL-03 MAIL-04 MAIL-05 -->

[MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L216) ordnet die Freigaben der aktuellen Verbindung und dem Archivstandort zu. IMAP verarbeitet Nachrichten über UID und Postfachkontext. JMAP verwaltet Konto, Mitgliedschaften und Änderungsstände. [ArchiveFiles](../src/main/java/de/neitzel/archiver/core/ArchiveFiles.java#L62) schützt aktive und ungeklärte Bindungen auch bei Aktionen auf übergeordneten Ordnern.

## Aufbewahrung und Serverlöschung
<!-- doc: id=retention.implementation kind=implementation audience=developer -->
<!-- relates: KEEP-01 KEEP-02 KEEP-03 KEEP-04 KEEP-05 -->

[MailAccounts](../src/main/java/de/neitzel/archiver/archive/MailAccounts.java#L231) wechselt aus dem geprüften Zustand in die freigegebene Phase. [ImapImport](../src/main/java/de/neitzel/archiver/archive/ImapImport.java#L597) prüft die UID-Zuordnung und verwendet gezieltes Entfernen. [JmapImport](../src/main/java/de/neitzel/archiver/archive/JmapImport.java#L354) grenzt löschbare Nachrichten anhand von Zustand, Mitgliedschaften und nachgewiesenen Kopien ein. Eine Berechtigung gilt für die aktuelle Sitzung.

## Designer und Buildinformationen
<!-- doc: id=preview-tools.implementation kind=implementation audience=developer -->
<!-- relates: TOOLS-01 TOOLS-02 TOOLS-03 -->

Die [Projektkonfiguration](../neitzel-fx-designer.json) aktiviert das Profil `designer-preview`. Die [Beispiele](../src/designer/resources/META-INF/neitzel-fx-designer/examples.properties) liefern kontrollierte Zustände über Testquellen. [ImportExamples](../src/designer/java/de/neitzel/archiver/ui/ImportExamples.java#L145) steuert den absichtlich angehaltenen Import. Die reguläre Anwendung zeigt Lizenzangaben aus [ProjectCredits](../src/main/java/de/neitzel/archiver/ui/ProjectCredits.java) über [AboutDialog](../src/main/java/de/neitzel/archiver/ui/AboutDialog.java).
