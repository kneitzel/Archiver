# Archiver · Benutzerhandbuch

[Betrieb und Fehlerbehebung](OPERATIONS.md) · [Entwicklung](DEVELOPMENT.md) · [Spezifikation](SPECIFICATION.md) · [Prüfbewertung](VERIFICATION.md) · [Übersicht](README.md)

Folgen Sie dem Ablauf oder wählen Sie eine einzelne Aufgabe. Die Kapitel nennen jeweils die benötigten Voraussetzungen und das erwartete Ergebnis.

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
<!-- doc: id=start.task kind=task audience=user -->
<!-- relates: OPEN-01 OPEN-02 OPEN-03 OPEN-04 -->

**Erste Sitzung mit einem Testordner**

1. Lege einen Testordner mit einer Textdatei an. Öffne ihn über **Archiv → Archiv schreibgeschützt öffnen …**. Kontrolliere die Datei im Stammordner. Die Statusleiste zeigt an, solange die Liste unvollständig ist.

2. Schließe das Archiv. Öffne es jetzt regulär. Nach der Prüfung kannst du Tags setzen. Öffne einen zweiten Testordner. Jedes Archiv hat sein eigenes Fenster. Das letzte bleibt nach dem Schließen des Archivs leer.

3. Prüfe unter **Hilfe → Über Archiver …** die Version. Bei einem Neustart ohne Argument kann das zuletzt erfolgreich geöffnete Archiv direkt wieder erscheinen.

## Ordnergrenzen und Sichtbarkeit
<!-- doc: id=rules.task kind=task audience=user -->
<!-- relates: FOLDER-01 FOLDER-02 -->

**Erlaubte Ablagen von ausgeblendeten Dateien unterscheiden**

1. Wähle **Bestand → Ordnerregeln …**. Erlaube im Testordner bei leerer Ausgangsliste nur `pdf` und `md`. Prüfe die Vorschau der betroffenen Dateien und Ordner vor dem Speichern.

2. Eine vorhandene TXT-Datei bleibt am Ort. Prüfe in **Formatregel**, ob die aktuelle Regel ihre erneute Ablage erlaubt.

3. Fehlt die Datei in der Liste, prüfe zusätzlich **Ordnerkonfiguration** und die allgemeinen Einstellungen für ausgeblendete Dateien. Ein Sichtbarkeitsfilter ändert die Zulässigkeit der Ablage nicht.

## Import und SingleFile
<!-- doc: id=import.task kind=task audience=user -->
<!-- relates: IMPORT-01 IMPORT-02 IMPORT-03 -->

**Eine Rechnung ablegen, ohne das Original zu ersetzen**

1. Öffne **Archiv → Datei importieren …** oder **SingleFile-Datei übernehmen …**. Beide Wege führen zum selben Dialog. Das Ausgangsdokument bleibt erhalten.

2. Prüfe bei `Rechnung-2026-4711.pdf` den vorgeschlagenen Unterordner und den endgültigen Namen. Eine [Namensregel](../README.md#namensregeln-bearbeiten) kann einen vorhandenen Unterordner auswählen. Schalte den Vorschlag ab, wenn du den Zielort selbst bestimmen möchtest.

3. Ergänze Tags und bestätige erst nach der Bestandsprüfung mit **Ablegen**. Bei einer Kollision übernimm einen freien Namen. Öffne die neue Datei und prüfe die Stichwörter.

## Identität, Tags und Dateiaktionen
<!-- doc: id=identity.task kind=task audience=user -->
<!-- relates: ENTRY-01 ENTRY-02 ENTRY-03 ENTRY-04 ENTRY-05 ENTRY-06 -->

**Verschieben, Kopieren und frühere Einträge zuordnen**

1. Klicke in die Spalte **Tags**, tippe ein Stichwort und bestätige mit **Enter**. Schließen mit **Esc** lässt gespeicherte Änderungen bestehen.

2. Verwende **Bestand → Verschieben oder umbenennen …**, um die Identität zu erhalten. Wähle **Kopie ablegen …** für einen unabhängigen Eintrag. Prüfe bei einer Mehrfachauswahl die Anzahl in der Statusleiste. **Strg/Cmd+A** bezieht sich auf die aktuelle Seite.

3. Nach einem externen Umzug starte **Neu einlesen**. Gibt es mehrere passende Kopien, öffne **Bestand → Frühere Archiveinträge zuordnen …**. Vergleiche Pfad und Inhalt, bevor du Tags und Leseposition einzeln übernimmst.

## Papierkorb und Wiederanlauf
<!-- doc: id=trash.task kind=task audience=user -->
<!-- relates: TRASH-01 TRASH-02 TRASH-03 TRASH-04 -->

**Eine Löschung sicher rückgängig machen**

1. Probiere **Löschen …** an einer markierten Testdatei aus. Öffne den Papierkorb unten rechts und prüfe ursprünglichen Ort und Löschzeit. Die untere Liste dient der Vorschau.

2. Wähle den Eintrag oben und **Wiederherstellen …**. Prüfe den freien Namen, wenn der alte Pfad bereits wieder belegt ist. Kontrolliere anschließend den Inhalt und die Tags.

3. Zum Suchen ohne Wiederherstellung aktiviere **Gelöschte Dateien einbeziehen**. **Endgültig löschen …** betrifft die gewählten Einträge samt Unterordnern. **Papierkorb leeren …** erfasst den gesamten Papierkorb. Beide Aktionen sind endgültig.

## Suche, Filter und Anzeigeprofile
<!-- doc: id=search.task kind=task audience=user -->
<!-- relates: FIND-01 FIND-02 FIND-03 -->

**Ein Dokument anhand seines Inhalts wiederfinden**

1. Öffne den gewünschten Ordner in einem eigenen Tab. Drücke **Strg/Cmd+F**, suche nach einem markanten Wort und ergänze bei Bedarf einen Tag. Die Suche erfasst auch Unterordner. Die Gruppierung im Grid betrifft die aktuelle Seite.

2. Blende **Volltextstatus** und **Betreff / Textausschnitt** ein. Bei PDF und EPUB öffnet **Zur Fundstelle …** den gewünschten Treffer. Prüfe bei fehlendem Inhalt auch Dateiname und Tags.

3. Speichere die Spaltenbelegung als benanntes **Anzeigeprofil**. Vergleiche einen Unterordner mit dem Ausgangsordner. Der aktuelle Suchbegriff bleibt beim Tab. Ein Mailkonto beginnt mit einer eigenen Profilgrenze.

## Lesen und Navigieren
<!-- doc: id=reading.task kind=task audience=user -->
<!-- relates: READ-01 READ-02 READ-03 -->

**Ein Buch an zwei Stellen öffnen und später weiterlesen**

1. Öffne ein PDF oder EPUB. Nutze **Strg/Cmd+←** und **Strg/Cmd+→** für die Nachbarseite bzw. das nächste Kapitel. Wechsle bei Bedarf die Größe nur in diesem Tab.

2. **Öffnen** aktiviert die bestehende Ansicht. Mit **Öffnen in neuem Tab** vergleichst du zwei Stellen. Schließe nach einer bewussten Bewegung die Ansicht und prüfe beim erneuten Öffnen die Lesestelle.

3. Bei Bildern schalten die Pfeiltasten durch die sichtbaren Bilder. Prüfe vor dem Start der Diashow Filter, ausgeblendete Dateien und die gewählte Sortierung.

## Text, HTML und Anhänge
<!-- doc: id=preview.task kind=task audience=user -->
<!-- relates: VIEW-01 VIEW-02 VIEW-03 VIEW-04 VIEW-05 -->

**Eine gespeicherte Webseite oder Nachricht prüfen**

1. Öffne die HTML-Datei zunächst ohne externe Medien. Archivierte Inhalte sind sofort nutzbar. **Externe Medien laden** kann Bildserver kontaktieren. Verwende die Freigabe nur für den gewünschten Tab.

2. Bei falsch dargestellten Umlauten in TXT wechsle **Zeichenkodierung** von **Auto** auf die bekannte Kodierung. Vergleiche den Text mit dem Original. Die vereinfachte RTF-Ansicht eignet sich nur eingeschränkt für Tabellen und Felder.

3. Wähle im EML-Tab einen Anhang. Speichere ihn bei Bedarf in einem getrennten Zielordner und prüfe den Dateinamen vor dem Öffnen. Das gespeicherte EML bleibt das Original.

## Lokale Mailkonten und Serverabgleich
<!-- doc: id=mail.task kind=task audience=user -->
<!-- relates: MAIL-01 MAIL-02 MAIL-03 MAIL-04 MAIL-05 -->

**Einen EML-Bestand einrichten und kontrolliert ergänzen**

1. Öffne **Mail → Mailkonten verwalten … → Neues Mailkonto …**. Verwende etwa `Mail/Privat`. Ein vorhandener EML-Ordner ist möglich. Verwende für ein zweites Konto `Mail/Buero`, keinen Unterordner von `Mail/Privat`.

2. Prüfe den lokalen Bestand. Stelle nur bei gewünschtem Abruf über **Serververbindung …** IMAP oder JMAP ein. Aktiviere den Abgleich und wähle **Abrufen ohne Löschen**.

3. Vergleiche die lokalen Nachrichten mit dem Bericht. Starte anschließend **Prüflauf ohne Löschen**. Der getrennte [Löschlauf](#aufbewahrung-und-serverlöschung) setzt eine weitere Entscheidung voraus.

## Aufbewahrung und Serverlöschung
<!-- doc: id=retention.task kind=task audience=user -->
<!-- relates: KEEP-01 KEEP-02 KEEP-03 KEEP-04 KEEP-05 -->

**Nachweise vor einer Serverlöschung prüfen**

1. Belasse es für eine reine Archivierung beim Abruf ohne Löschen. Prüfe vor jeder Freigabe eine unabhängige Sicherung und die geltende Aufbewahrungsfrist.

2. Kontrolliere Konto, Archivort und positive Frist. Prüfe den Bericht des [Prüflaufs](#lokale-mailkonten-und-serverabgleich). Übersprungene Fälle sind ungeklärt. **Serverlöschungen freigeben** autorisiert erst nach Prüfung und Bestätigung den gesonderten Schritt.

3. Nutze **Löschlauf starten** nur mit beabsichtigtem Servereingriff. Die lokale EML soll erhalten bleiben. Entziehe die Freigabe, sobald der Vorgang abgeschlossen ist.

## Designer und Buildinformationen
<!-- doc: id=preview-tools.task kind=task audience=user -->
<!-- relates: TOOLS-01 TOOLS-02 TOOLS-03 -->

**Eine geänderte Oberfläche mit Beispieldaten prüfen**

1. Öffne `ImportForm.fxml` im Neitzel Designer. Wähle **Form preview → Build and Refresh** und **Import · Namenskollision**. Starte die interaktive Vorschau.

2. Übernimm den freien Namen und prüfe den endgültigen Zielpfad. Vergleiche den gesperrten Zustand während des Schreibauftrags mit dem Beispiel **Import · Ablage läuft**.

3. Beende die Vorschau. Prüfe bei einem regulären Programmstart über **Hilfe → Über Archiver …** die Versions- und Modulhinweise unabhängig von einem geöffneten Archiv.
