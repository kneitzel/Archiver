# Suche, Filter und Anzeigeprofile

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=search.task kind=task audience=user -->
<!-- relates: FIND-01 FIND-02 FIND-03 -->

**Ein Dokument anhand seines Inhalts wiederfinden**

1. Öffne den gewünschten Ordner in einem eigenen Tab. Drücke **Strg/Cmd+F**, suche nach einem markanten Wort und ergänze bei Bedarf einen Tag. Die Suche erfasst auch Unterordner. Die Gruppierung im Grid betrifft die aktuelle Seite.

2. Blende **Volltextstatus** und **Betreff / Textausschnitt** ein. Bei PDF und EPUB öffnet **Zur Fundstelle …** den gewünschten Treffer. Prüfe bei fehlendem Inhalt auch Dateiname und Tags.

3. Speichere die Spaltenbelegung als benanntes **Anzeigeprofil**. Vergleiche einen Unterordner mit dem Ausgangsordner. Der aktuelle Suchbegriff bleibt beim Tab. Ein Mailkonto beginnt mit einer eigenen Profilgrenze.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| FIND-01 | Ein lesbares EPUB und ein beschädigtes PDF werden erfasst. | Die EPUB-Fundstelle verweist auf einen Absatz. Das PDF meldet die eingeschränkte Lesbarkeit. |
| FIND-02 | Ein benanntes Profil wird aus einer weiteren Benutzersicht geöffnet. | Es gehört zum Archiv. Schreibgeschütztes Öffnen erlaubt keine bleibende Profiländerung. |
| FIND-03 | Numerische Sortierung ist aktiv und die Dateinamen enthalten mehrere Zahlen. | Nur der letzte Zähler vor der Endung erhält die numerische Ordnung. |

## Aufbau
<!-- doc: id=search.implementation kind=implementation audience=developer -->
<!-- relates: FIND-01 FIND-02 FIND-03 -->

[DocumentContent](../../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L108) gewinnt Text, Metadaten und Fundstellen. [DocumentIndex](../../src/main/java/de/neitzel/archiver/core/DocumentIndex.java#L140) aktualisiert den abgeleiteten Bestand. [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L755) berücksichtigt optional gelöschte Dateien. [FolderViewSettings](../../src/main/java/de/neitzel/archiver/ui/FolderViewSettings.java) trennt persönliche Layouts von archivweiten Profilen. [FileNameOrder](../../src/main/java/de/neitzel/archiver/ui/FileNameOrder.java#L19) berechnet beim numerischen Sortieren einen Schlüssel für den Zähler am Ende des Namens.

## Betrieb und Wiederherstellung
<!-- doc: id=search.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: FIND-01 FIND-02 FIND-03 -->

Warte das Ende des Scans ab. Prüfe Suchbereich und Filter in einem neuen Tab. Nutze bei externen Änderungen **Neu einlesen** und bei veralteten Fundstellen **Volltextindex neu aufbauen**. Belasse `archiver.sqlite` im Archiv, denn dort liegen auch die individuellen Daten. Eine Datei ohne extrahierbare Textschicht erhält durch den Neuaufbau keine Texterkennung.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| FIND-01 | [DocumentContent](../../src/main/java/de/neitzel/archiver/document/DocumentContent.java#L108), [DocumentIndex](../../src/main/java/de/neitzel/archiver/core/DocumentIndex.java#L203) | **Belegt** · [ReadingAndSearchTest](../../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L42) · Die Prüfung vergleicht Absatznummer und Volltextstatus. |
| FIND-02 | [FolderViewSettings](../../src/main/java/de/neitzel/archiver/ui/FolderViewSettings.java#L192), [LocalArchive](../../src/main/java/de/neitzel/archiver/core/LocalArchive.java#L927) | **Belegt** · [FolderViewControlsTest](../../src/test/java/de/neitzel/archiver/ui/FolderViewControlsTest.java#L201) · Zwei Einstellungsorte und eine gesperrte Änderung werden verglichen. |
| FIND-03 | [FileNameOrder](../../src/main/java/de/neitzel/archiver/ui/FileNameOrder.java#L19) | **Belegt** · [FileNameOrderTest](../../src/test/java/de/neitzel/archiver/ui/FileNameOrderTest.java#L36) · Geprüft sind auch führende Nullen. |

Die Prüfungen verwenden kleine Dokumente mit definiertem Inhalt. Sie treffen keine Aussage über Laufzeit oder Speicherbedarf sehr großer Archive.
