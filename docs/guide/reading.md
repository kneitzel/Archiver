# Lesen und Navigieren

[Handbuch](../README.md) · [Regeln](#functional-specification) · [Nachweise](#verification-by-rule)

## Anleitung
<!-- doc: id=reading.task kind=task audience=user -->
<!-- relates: READ-01 READ-02 READ-03 -->

**Ein Buch an zwei Stellen öffnen und später weiterlesen**

1. Öffne ein PDF oder EPUB. Nutze **Strg/Cmd+←** und **Strg/Cmd+→** für die Nachbarseite bzw. das nächste Kapitel. Wechsle bei Bedarf die Größe nur in diesem Tab.

2. **Öffnen** aktiviert die bestehende Ansicht. Mit **Öffnen in neuem Tab** vergleichst du zwei Stellen. Schließe nach einer bewussten Bewegung die Ansicht und prüfe beim erneuten Öffnen die Lesestelle.

3. Bei Bildern schalten die Pfeiltasten durch die sichtbaren Bilder. Prüfe vor dem Start der Diashow Filter, ausgeblendete Dateien und die gewählte Sortierung.

## Functional specification

| ID | Ausgangslage und Handlung | Erwartetes Ergebnis |
| --- | --- | --- |
| READ-01 | Eine neuere Leseposition stammt aus einer schreibgeschützten Sitzung. | Beim erneuten beschreibbaren Öffnen derselben Fassung gewinnt die neuere lokale Position. |
| READ-02 | Eine veränderte Ausgabe enthält die frühere Textstelle mehrfach. | Es wird keine beliebige Fundstelle als eindeutig übernommen. |
| READ-03 | Eine Datei wird unter Beibehaltung der Identität umbenannt. | Die Größeneinstellung bleibt für denselben Inhalt abrufbar. |

## Aufbau
<!-- doc: id=reading.implementation kind=implementation audience=developer -->
<!-- relates: READ-01 READ-02 READ-03 -->

[DocumentViews](../../src/main/java/de/neitzel/archiver/ui/DocumentViews.java) erstellt formatabhängige Ansichten. [ReadingTracker](../../src/main/java/de/neitzel/archiver/ui/ReadingTracker.java#L40) erfasst bewusste Bewegungen. [ReadingProgress](../../src/main/java/de/neitzel/archiver/core/ReadingProgress.java#L111) ordnet Positionen einer Dateifassung zu und prüft bei einer neuen Ausgabe die Textstelle. [ViewScale](../../src/main/java/de/neitzel/archiver/core/ViewScale.java#L104) speichert die bewusste Größenwahl unabhängig von der Position. [SlideshowPane](../../src/main/java/de/neitzel/archiver/ui/SlideshowPane.java#L78) aktualisiert Bild und Beschriftung.

## Betrieb und Wiederherstellung
<!-- doc: id=reading.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: READ-01 READ-02 READ-03 -->

Schreibgeschützte Sitzungen speichern Fortschritt im lokalen Profil. Öffne später dieselbe Archivfassung beschreibbar. Abweichende Inhalte und ein anderer Archivort können die Zuordnung verhindern. Wenn der frühere Absatz mehrfach vorkommt, suche die Stelle anhand des Kontexts und setze sie durch Lesen neu. Behandle Hinweise auf fehlende Positionen getrennt von PDF-Ladefehlern.

## Verification by rule

| Regel | Umsetzung | Prüfbeleg und Grenze |
| --- | --- | --- |
| READ-01 | [ReadingProgress](../../src/main/java/de/neitzel/archiver/core/ReadingProgress.java#L111) | **Belegt** · [ReadingAndSearchTest](../../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L219) · Der Test vergleicht den wiederhergestellten Anker. |
| READ-02 | [ReadingProgress](../../src/main/java/de/neitzel/archiver/core/ReadingProgress.java#L172) | **Belegt** · [ReadingAndSearchTest](../../src/test/java/de/neitzel/archiver/core/ReadingAndSearchTest.java#L180) · Die Suche nach einem Anker liefert im mehrdeutigen Fall keine Zuordnung. |
| READ-03 | [ViewScale](../../src/main/java/de/neitzel/archiver/core/ViewScale.java#L56) | **Belegt** · [ScanAndScaleTest](../../src/test/java/de/neitzel/archiver/core/ScanAndScaleTest.java#L137) · Verglichen werden die Größen nach Umbenennen und Inhaltsänderung. |

Gezielte Tests für Bildschirmauflösung und Kapitelwechsel ergänzen die Prüfung der gespeicherten Werte. Prüfe bei Darstellungsfehlern zusätzlich den externen Betrachter mit derselben Datei.
