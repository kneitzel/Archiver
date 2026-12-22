# Archiver

Archiver ist eine eigenständige JavaFX-Anwendung für verzeichnisbasierte Archive. Sie öffnet Ordnerarchive, verwaltet Archiveinträge und Tags und bietet einen gemeinsamen Ablagedialog für Dateien und SingleFile-Exporte.

**[Handbuch und Spezifikation](docs/README.md)** · [Erste Schritte](docs/README.md#ein-erster-durchlauf-ohne-produktive-daten) · [Sicherung und Umzug](docs/README.md#was-gehört-wohin) · [Serverlöschungen](docs/USER_GUIDE.md#aufbewahrung-und-serverlöschung)

Unter **Hilfe → Über Archiver …** findest du die Version und den Projektlink. Der erste Reiter zeigt die MIT-Lizenz von Archiver. In **Verwendete Projekte** und **Entwicklung und Tests** stehen unter jedem Projektlink die einzelnen Module mit Version und Lizenz.

## Archiv öffnen

1. Über **Archiv → Archiv öffnen …** einen vorhandenen Ordner auswählen. Ein leerer Ordner kann als neues Archiv dienen. Beim ersten beschreibbaren Öffnen legt Archiver `archiver.sqlite` an. Der Katalog speichert den Dateibestand und die Ersterfassung mit Pfaden relativ zur Archivwurzel.
   Während Archiver den Bestand prüft, kannst du weitere Archive öffnen, Einstellungen ändern, Ordner aufklappen, suchen und Dateien lesen. Die Statusleiste zeigt die laufende Phase, Zähler und den Umfang der Teilansicht. Die Suche berücksichtigt zunächst bekannte Dateinamen und den zuletzt gespeicherten Volltextindex. Die rekursive Ansicht wächst mit den verfügbaren Ordnern. Archiver prüft sichtbare Dokumente vor dem Öffnen und verknüpft Vorschauen erst nach inhaltlicher Bestätigung mit gespeicherten Einträgen.

   Tags lassen sich nach der Identitätsprüfung bereits während der Indizierung bearbeiten. Du kannst Importe und SingleFile-Ablagen vorher vorbereiten. Bestätige die Ablage nach Abschluss der Prüfung. **Neu einlesen** startet nach einem Fehler einen neuen Versuch. Der Entwurf bleibt offen. Beim Schließen bricht die laufende Suche nach Dateien ab. Bereits begonnene Schreibvorgänge können noch abgeschlossen werden. Den Serverabruf startest du separat über die Mailkonten.
2. Links einen Ordner doppelklicken oder im Kontextmenü **Öffnen** wählen. **In neuem Tab öffnen** behält die bisherige Liste mit ihren Filtern. Die lokale Symbolleiste schaltet zwischen **Ordner anzeigen** (direkte Unterordner und Dateien) und **Dateien rekursiv anzeigen** um. Die NeitzelLib DataGrid gruppiert die aktuelle Seite, zum Beispiel nach Ordner oder Dateityp. **Neu einlesen** erfasst Änderungen von außerhalb der App. **Volltextindex neu aufbauen** erstellt die abgeleiteten Suchdaten aus den Dateien erneut.
3. Über **Bestand → Ordnerregeln …** die lokale Beschreibung, die Dateiliste und den Mail-Typ bearbeiten. Vor dem Speichern zeigt Archiver, wie viele Dateien und Ordner neu betroffen sind. Betroffene Dateien bleiben am vorhandenen Pfad und in der Liste.
4. **Archiv → Archiv schreibgeschützt öffnen …** liest den Bestand und den vorhandenen Katalog ohne Schreibzugriff. Ein Ordner ohne Katalog lässt sich auf diesem Weg ebenfalls ansehen.

Unter **Archiv → Zuletzt geöffnet** stehen die letzten zehn erfolgreich geöffneten Archive. Beim Start ohne Archivargument öffnet Archiver den jüngsten Eintrag im gespeicherten Öffnungsmodus, sofern der Ordner verfügbar ist. Unter macOS liegen die Benutzereinstellungen in `~/Library/Application Support/Archiver/config.json`.

Ist im aktuellen Fenster bereits ein Archiv geöffnet, öffnet Archiver das nächste Archiv in einem eigenen Fenster. **Archiv → Archiv schließen** beendet die Sitzung des aktuellen Fensters. Sind weitere Archivfenster offen, schließt sich das aktuelle Fenster. Das letzte Archivfenster bleibt leer geöffnet.

In der Dateiliste wählt ein Klick eine Zeile aus. Strg-Klick (macOS: Cmd-Klick) ergänzt oder entfernt einzelne Zeilen; Umschalt-Klick wählt einen zusammenhängenden Bereich. Strg/Cmd-A markiert die sichtbaren Zeilen der aktuellen Seite, Escape hebt die Auswahl auf. Die Statusleiste zeigt die Anzahl ausgewählter Einträge. Aktionen für eine einzelne Datei sind nur bei genau einem ausgewählten, sichtbaren Eintrag aktiv.

Ein Klick in die Spalte **Tags** öffnet die Tag-Eingabe direkt an der Datei, auch wenn sie noch keine Tags hat. Beim Tippen erscheinen passende Tags aus dem Archiv. Wähle einen Vorschlag oder füge einen neuen Tag mit **Enter** oder **+** hinzu. Über **×** entfernst du einen Tag. Jede Änderung wird sofort gespeichert. Ein Klick außerhalb oder **Esc** schließt die Eingabe.

Ein Rechtsklick auf eine Zeile bietet **Öffnen**, **Öffnen in neuem Tab**, **Öffnen in externer Anwendung** sowie **Verschieben …** und **Löschen …**. Das Öffnen betrifft die angeklickte Zeile; Verschieben und Löschen betreffen alle ausgewählten sichtbaren Einträge, einschließlich ganzer Ordner samt Inhalt. Bei unterstützten Dokumentformaten öffnet **Öffnen in neuem Tab** eine zusätzliche interne Ansicht. Für andere Dateiformate steht das externe Öffnen zur Verfügung.

**Verschieben …** fragt nach einem Zielordner im Archiv. Identität, Tags und Leseposition bleiben erhalten; Katalog und Volltextindex werden gemeinsam aktualisiert. Namenskollisionen, Ziele im eigenen Unterbaum und unzulässige Dateiformate verhindern die gesamte Aktion. Für E-Mails mit aktiver Serverbindung, die beim letzten Abgleich noch vorhanden oder nicht abschließend geprüft waren, sind **Verschieben …** und **Löschen …** deaktiviert. Enthält ein ausgewählter Ordner eine solche E-Mail oder ist ein Eintrag einer Mehrfachauswahl betroffen, gelten beide Sperren für die gesamte Auswahl.

Löschen, Verschieben und Umbenennen aktualisieren nur die betroffenen Archiveinträge, Ordnerpfade und Suchdaten. Unbeteiligte Dateien werden dabei nicht erneut eingelesen oder gehasht. Verschobene Dokumente behalten ihre vorhandenen Volltextinhalte und Fundstellen; beim Umbenennen wird der suchbare Dateiname angepasst. Änderungen von außerhalb der Anwendung werden weiterhin über **Neu einlesen** abgeglichen.

## Papierkorb

**Löschen …** verschiebt Dateien und ganze Ordner nach Bestätigung in den lokalen Papierkorb des Archivs. Die Dateien liegen unter `.Trash/<eindeutige ID>/<Originalname>`; gleichnamige Dateien und wiederholte Löschungen desselben Pfades bleiben getrennt. `.Trash` ist für Archiver reserviert und wird vom normalen Einlesen und vom Ordnerbaum ausgeschlossen. Metadaten und Volltextinhalte bleiben erhalten.

Der **Mülleimer-Button unten rechts** zeigt die Anzahl der Papierkorbeinträge und öffnet die Papierkorbseite. Sie zeigt Originalnamen, ursprüngliche Orte und Löschzeitpunkte; die untere Tabelle enthält die Dateien der ausgewählten Einträge. Das Kontextmenü der oberen Liste bietet **Öffnen**, **Wiederherstellen …** und **Endgültig löschen …**. Wiederherstellen bietet Zielordner und Namen an und schlägt bei belegten Pfaden einen freien Namen vor. Vorhandene Dateien werden nicht überschrieben. Tags, Dokumentidentität und Leseposition bleiben erhalten. Ein enthaltenes Mailkonto wird im Papierkorb aus der Kontoliste ausgeblendet; beim Wiederherstellen bleiben seine Einstellungen erhalten und die Freigaben für den Serverabgleich beginnen erneut deaktiviert.

Der Knopf **Löschen …** links entfernt nur die ausgewählten Papierkorbeinträge endgültig, bei Ordnern samt Inhalt. **Papierkorb leeren …** steht rechts und entfernt alle Einträge. Beide Aktionen fragen vor dem endgültigen Löschen nach. Die untere Dateiliste dient der Vorschau; ihr Kontextmenü öffnet die einzelne Datei.

Unter **Bearbeiten → Suchen …** ergänzt **Gelöschte Dateien einbeziehen** die Ergebnisse um Dateien im Papierkorb. Die Option ist standardmäßig aus. Papierkorbtreffer zeigen ihren ursprünglichen Pfad und den Status **Gelöscht**; sie können geöffnet, aber nicht nochmals gelöscht oder verschoben werden. Auch **Neu einlesen** und **Volltextindex neu aufbauen** erhalten ihre Suchbarkeit.

**Papierkorb leeren …** entfernt nach einer gesonderten Bestätigung Dateien, Metadaten und Suchdaten endgültig. Fehlgeschlagene Löschungen bleiben mit einer Fehlermeldung gelistet und werden beim erneuten Leeren oder beim nächsten beschreibbaren Öffnen wieder versucht. Ein in der Archivdatenbank gespeichertes Operationsjournal ermöglicht, unterbrochene Papierkorbverschiebungen und Wiederherstellungen beim nächsten Öffnen abzuschließen. Ein Archiv mit noch offenen Operationen muss dafür zunächst beschreibbar geöffnet werden. Die Pfade bleiben relativ zur Archivwurzel, sodass der Papierkorb mit dem Archiv umziehen kann.

## Mailkonto anlegen und abgleichen

Öffne **Mail → Mailkonten verwalten … → Neues Mailkonto …**. Gib einen Kontonamen und einen Ordnerpfad relativ zum Archiv ein, zum Beispiel `Meine Emails/Privat`. Archiver legt fehlende Ordner an oder verwendet einen vorhandenen EML-Ordner. Jedes Konto braucht einen eigenen Mail-Teilbaum. Ein gemeinsamer Sammelordner kann mehrere Konten enthalten.

Das Konto beginnt als lokaler EML-Bestand. Über **Serververbindung …** kannst du IMAP oder JMAP einrichten und Zugangsdaten im Systemschlüsselbund speichern. Vorhandene EML-Dateien lassen sich wie andere Archivdateien ablegen, anzeigen und durchsuchen. Die automatische Übernahme von Konten aus alten MailArchive-Datenbanken oder aus `config.yml` ist entfallen. Bereits eingerichtete und früher übernommene Konten stehen in der Kontenliste.

1. **Mailabgleich aktivieren** schaltet Abruf und Prüflauf für das gewählte Konto frei.
2. **Abrufen ohne Löschen** ist jederzeit nach Aktivierung möglich. **Prüflauf ohne Löschen** prüft die Zuordnungen gegen die Servernachrichten und zeigt bestätigte und übersprungene Fälle.
3. Bei positiver Aufbewahrungsfrist kannst du **Serverlöschungen freigeben** wählen. Falls noch ein Prüflauf fehlt, führt die Schaltfläche zuerst durch einen Prüflauf ohne Löschen. Anschließend bestätigst du die Freigabe separat. Sie gilt für Konto, Verbindung und geöffneten Archivstandort. Beim erneut geöffneten Archiv beginnt der Ablauf mit deaktiviertem Abgleich.
4. **Löschlauf starten** löst den getrennten Lauf aus. Vor der Löschung werden Serveridentität, Alter und vollständige Bytegleichheit mit der lokalen EML geprüft. Die lokale EML bleibt erhalten. Du kannst die Freigabe auch widerrufen.

## Ordneransicht und Anzeigeprofile

Unter **Archiv → Einstellungen … → Zähler vor der Dateiendung numerisch sortieren** kannst du die Reihenfolge für nummerierte Dateien ändern. Dann steht `Bild-2.png` vor `Bild-10.png`. Archiver berücksichtigt die letzte Ziffernfolge direkt vor der Dateiendung. Die Einstellung gilt für die Spalte **Name / Pfad** in Ordneransichten und Suchergebnissen sowie für neu geöffnete Bildansichten und Diashows. Sie wird pro Benutzer gespeichert und ist standardmäßig ausgeschaltet.

Archiver speichert Spaltenauswahl, Reihenfolge, Breiten, Sortierung, Gruppierung und Zeilen pro Seite automatisch für den aktuellen Ordner. Such- und Spaltenfilter bleiben tabbezogen. Individuelle Layoutänderungen liegen in der Benutzerkonfiguration und lassen sich auch in schreibgeschützt geöffneten Archiven speichern.

Das Spaltenmenü bietet zusätzliche Metadaten aus den Dateien. Für EML sind das **Betreff**, **Absender**, **An**, **CC** und **Nachrichtendatum**. EPUB bietet **Buchtitel**, **Autor(en)**, **Verlag** und **Sprache**. Fehlende Angaben bleiben leer. Archiver erfasst die Werte beim Einlesen, auch für bereits katalogisierte Dateien.

Im Feld **Anzeigeprofil** kannst du ein Profil auswählen oder einen neuen Namen eingeben. Das Diskettensymbol speichert die aktuelle Ansicht. **Standard** zeigt die bisherige Ansicht mit ausgeblendeten Metadatenspalten. Ab dem Basisordner eines Mailkontos gilt automatisch **Email** mit Betreff, Absender, CC und Nachrichtendatum. **Sent Emails** kannst du für Gesendet-Ordner auswählen. Es zeigt **An** anstelle von **Absender**.

Unterordner ohne eigene Profilauswahl erben das nächstgelegene Profil innerhalb ihrer Profilgrenze. Am Basisordner eines Mailkontos beginnt die Vererbung mit **Email**, sofern dort kein Profil ausgewählt ist. Lokale Layoutänderungen haben Vorrang. Der Rücksetzknopf neben der Profilauswahl entfernt diese Änderungen für den aktuellen Ordner.

Unter **Profile …** lassen sich eigene Profile löschen. Betroffene Ordner erben anschließend wieder. Gespeicherte Änderungen an einem Standardprofil gehören zum Archiv. **Auf Standard zurücksetzen** stellt die eingebaute Fassung wieder her und erhält die Zuordnungen zum Profil.

Benannte Anzeigeprofile und ihre Ordnerzuordnungen liegen in der Archivdatenbank und ziehen mit dem Archiv um. Ein schreibgeschützt geöffnetes Archiv zeigt die gespeicherten Profile an. Änderungen an Profilen oder Zuordnungen benötigen Schreibzugriff. Beim ersten beschreibbaren Öffnen übernimmt Archiver die bisherigen Profile, die einem Ordner dieses Archivs zugeordnet waren. Globale Profile ohne Zuordnung bleiben in der alten Benutzerkonfiguration.

## Dokumentgröße und Textvorschau

Mit **−**, **+** und der Prozentanzeige verkleinerst, vergrößerst oder normalisierst du den Inhalt des aktuellen Tabs. In Text-, HTML-, E-Mail- und Bildansichten funktionieren auch **Strg/Cmd −**, **Strg/Cmd +** und **Strg/Cmd 0**, wenn der Fokus im Leser liegt. Bei Bildern entspricht 100 % der eingepassten Ansicht. Größere Bilder lassen sich verschieben. PDF verwendet die Zoomliste, EPUB die Schriftgröße in Pixeln. Ein Klick auf die Pixelzahl stellt 18 px wieder her.

Archiver merkt sich die letzte bewusste Änderung je Datei und Benutzer im lokalen Profil. Andere offene Tabs behalten ihre eigene Größe. Änderungen am Dokument erzeugen eine neue Zuordnung. Ohne dauerhafte Dokument-ID zählt im schreibgeschützten Archiv der Pfad zusammen mit dem geprüften Inhalt. Eine noch unbestätigte Vorschau speichert erst nach erfolgreicher Zuordnung.

TXT erscheint als reiner Text mit Zeilenumbrüchen, Leerzeilen und Einrückungen. Unter **Zeichenkodierung** zeigt **Auto** die verwendete Kodierung an. Archiver berücksichtigt vorhandene Byte Order Marks (BOM), erkennt typische UTF-16- und UTF-32-Muster auch ohne BOM und versucht anschließend UTF-8. Falls das fehlschlägt, nimmt Archiver Windows-1252 an. Bei falschen Umlauten oder dem Ersatzzeichen � wähle im selben Tab eine andere Kodierung, etwa ISO-8859-1, IBM850 (DOS) oder x-MacRoman. Die Auswahl gilt für den aktuellen Tab und verändert die Datei nicht. Bei größeren Dateien zeigt Archiver die ersten 2 MiB an. Die Suche findet TXT über Dateinamen und Tags.

RTF bietet eine vereinfachte Vorschau mit Absätzen, Fettdruck, Kursivschrift und Unterstreichung sowie eine eingeschränkte Volltextsuche. Bei Tabellen, Bildern, Feldern oder wichtigen Beträgen bitte über **Extern öffnen** das Original prüfen. Die RTF-Vorschau unterstützt Dateien bis 2 MiB.

## Suchen, anzeigen und weiterlesen

JPG/JPEG, PNG, GIF und BMP lassen sich in einem Dokument-Tab anzeigen. **Vorheriges Bild** und **Nächstes Bild** sowie die Pfeiltasten links und rechts wechseln im selben Tab zwischen den sichtbaren Bildern des Ordners. **Diashow starten** im Kontextmenü eines Ordners oder Bilds zeigt dieselben Bilder in Dateinamensreihenfolge. Bei einem Bild beginnt die Diashow mit der Auswahl. Im Diashow-Tab stehen **Zurück**, **Pause** und **Weiter** zur Verfügung. Die manuellen Pfeile sind am ersten beziehungsweise letzten Bild gesperrt. Die automatische Wiedergabe beginnt nach dem letzten Bild wieder vorne.

- **Bearbeiten → Suchen …** öffnet die Suchleiste im Inhalts-Tab, auch im abgedockten Fenster. Der Kurzbefehl ist **⌘F** beziehungsweise **Strg+F**. Ein Suchbegriff oder Tag-Filter schaltet auf die rekursive Dateiansicht um. Die Spalte **Name / Pfad** zeigt Treffer relativ zum aktuellen Ordner. In `a/b` erscheint `a/b/c/someFile` als `c/someFile`. Mit **Gesamtes Archiv** beginnt der Pfad an der Archivwurzel. **×** oder **Esc** schließt die Leiste, leert die Filter und stellt die vorige Ansicht wieder her. Die Volltextsuche berücksichtigt Wortanfänge in Dateinamen und lesbaren Inhalten. Alle Suchwörter und alle durch Kommas getrennten Tags müssen passen.
- Unterstützte Dokumente (PDF, EPUB, HTML, Markdown, TXT, RTF und EML) öffnen aus Dateiliste, Suche und Papierkorb als Tabs im Hauptfenster. Normales **Öffnen** aktiviert einen bereits geöffneten Tab desselben Dokuments; **Öffnen in neuem Tab** erzeugt eine zusätzliche Ansicht. Ziehe einen Tab aus dem Hauptfenster, um ihn in einem eigenen Fenster zu lesen. Du kannst ihn in die Hauptanwendung zurückziehen. Über **Archiv → Archivübersicht anzeigen** erreichst du die Dateiliste.
- Unter dem geöffneten Dokument zeigen **Tags** und **Datei** die Stichwörter und den Dateistatus. Die kompakte Tag-Eingabe bleibt links sichtbar und schlägt bekannte Tags aus dem Archiv vor. Enter oder das grüne **+** fügt einen Tag hinzu; vorhandene Tags erscheinen direkt dahinter. Das × entfernt den betreffenden Tag vom Dokument.
- Die Spalte **Betreff / Textausschnitt** zeigt bei E-Mails den Betreff, solange kein Suchausschnitt vorliegt. **Formatregel** zeigt, ob die Dateiendung nach den wirksamen Ordnerregeln erlaubt ist.
- Ein Treffer zeigt einen Textausschnitt. Über **Zur Fundstelle …** lassen sich PDF-Seiten oder EPUB-Kapitel und -Absätze einzeln öffnen. Ein Doppelklick oder die Eingabetaste öffnet den Eintrag regulär. Der **Volltextstatus** erklärt fehlenden oder eingeschränkten Text, etwa bei Scan-PDFs ohne Textschicht, geschützten EPUBs und beschädigten Dateien. Die Einträge bleiben über Dateiname und Tags auffindbar.
- Die internen Ansichten öffnen PDF und EPUB an der gespeicherten Stelle. Mit **Strg+←/→** beziehungsweise **⌘←/→** wechselst du zur vorherigen oder nächsten PDF-Seite oder zum entsprechenden EPUB-Kapitel. PDF merkt sich Seite und relative Position, EPUB den sichtbaren Absatz. Archiver speichert nach einer kurzen Lesepause und beim Schließen. Ein Sprung aus der Suche allein lässt den Lesefortschritt bestehen. **Extern öffnen** übergibt die Datei an das Betriebssystem.
- Im schreibgeschützten Modus liegt der Suchindex im Arbeitsspeicher. Neue Lesepositionen liegen im lokalen Archiver-Profil. Beim beschreibbaren Öffnen derselben Archivfassung gewinnt die neuere Position für denselben Archiveintrag und Dateiinhalt. Archivkopien an anderen Orten behalten ihre eigenen lokalen Lesepositionen.

HTML-Tabs starten ohne externe Bilder. **Externe Medien laden** gibt HTTP-/HTTPS-Bilder nur für den jeweiligen geöffneten Tab frei; beim erneuten Öffnen ist wieder ein Klick erforderlich. Dabei werden die Bildserver kontaktiert. JavaScript und eingebettete Webseiten bleiben gesperrt, die archivierte Datei bleibt unverändert. Relative Bildadressen benötigen eine gültige Web-Basisadresse im HTML-Dokument.

HTML-Tabs verwenden `de.neitzel.fx.control.HtmlViewer` aus NeitzelLib; Archiver verwaltet weiterhin Tabs, Metadaten und Suchindex. HTML-Dateien, insbesondere SingleFile-Seiten, behalten ihre gespeicherten Stylesheets, Klassen, Inline-Styles, eingebetteten Schriftarten und CSS-Hintergrundbilder. Eingebettete SVG-Bilder werden angezeigt; Inline-SVGs erscheinen als isolierte Bilder. Eingebettete WebP-Bilder werden für die Vorschau im Hintergrund nach PNG umgewandelt. Die Originaldatei und die Textaufbereitung für die Suche bleiben unverändert. JavaScript-basierte Seitenfunktionen und externe Stylesheets bleiben deaktiviert. Ein bereits ohne Bilddaten gespeicherter Platzhalter kann dadurch nicht ergänzt werden.

EPUB verwendet eine lokale Darstellung mit Archiver-Typografie und unterstützt lesbare EPUB-2- und EPUB-3-Kapitel und eingebettete Rasterbilder. Geschützte EPUB-Inhalte und Scan-Text ohne Textschicht sind über ihre Metadaten auffindbar. [EPUB-Spezifikation](https://www.w3.org/TR/epub-33/)

## Neitzel Designer einrichten

Die versionierte `neitzel-fx-designer.json` im Archiver-Projektordner wählt den Kontext `archiver`. Für **Build and Refresh** aktiviert der Kontext das Maven-Profil `designer-preview`, das drei Verzeichnisse in den Maven-Testbuild einbindet. [Projektkonfiguration](neitzel-fx-designer.json)

- `src/designer/java` enthält die Provider und Beispieldaten für die Vorschau.
- `src/designer/resources` enthält Ressourcen für die Vorschau, darunter FXML und den Beispielkatalog `META-INF/neitzel-fx-designer/examples.properties`.
- `src/designer/test/java` enthält die automatisierten Tests der Vorschau.

Beim Öffnen einer FXML-Datei kann der installierte **Neitzel Designer** zwei lokale Einstellungsdateien im Archiver-Projektordner anlegen, falls sie fehlen.

- `.neitzel-fx-designer/host.properties` verbindet den Editor mit der Projektkonfiguration, Maven und den Designer-Worker-JARs.
- `.neitzel-fx-designer/runtimes.json` ordnet dem Namen `java25` die lokalen JDK-Pfade für Build und Vorschau zu.

Git ignoriert den gesamten Ordner `.neitzel-fx-designer/`. Die Pfade zu lokal installierten Werkzeugen und JDKs gehören in diese lokalen Dateien.

## Konten, Papierkorb und Lesewerkzeuge im IntelliJ-Designer

Das jeweilige Formular direkt mit **Neitzel Designer** öffnen. Unter **Form preview → Build and Refresh** ein Beispiel wählen und **Interactive preview** starten.

| Formular | Beispiel und Bedienung |
| --- | --- |
| `MailControls.fxml` | **Mailkonten · Bereit** enthält „Privat“ ohne Serverprofil und „Büro“ mit fiktivem IMAP-Profil. Bei „Büro“ den Abgleich aktivieren und einen Prüflauf auslösen. Der Status meldet Aktion und Konto. **Mailkonten · Abruf läuft** zeigt die gesperrten Aktionen. |
| `TrashPane.fxml` | **Papierkorb · Drei Dateien** enthält den Ordner „Belege“ mit zwei Dateien und „Notiz.txt“. Die Auswahl steuert die untere Dateiliste. Löschen, Wiederherstellen und Leeren ändern die Beispielsitzung. **Papierkorb · Leer** zeigt den Ausgangszustand ohne Einträge. |
| `ReaderNavigation.fxml` und `SlideshowToolbar.fxml` | Drei Bildnamen zeigen die Position in der Bildfolge. In der Diashow startet **Abspielen** den automatischen Wechsel. **Pause** hält ihn an. |
| `PdfToolbar.fxml` und `EpubToolbar.fxml` | Drei Beispielseiten oder Kapitel machen die Navigationsgrenzen sichtbar. Seiteneingabe, Zoom, Kapitelauswahl und Schriftgröße wirken auf den angezeigten Beispieltext. |
| `AttachmentToolbar.fxml` | Ohne Auswahl sind Öffnen und Speichern gesperrt. Für `Lieferschein.txt` sind beide verfügbar. `Messdaten.bin` lässt sich mit seinem Originalnamen in den Sitzungsordner exportieren. Der Öffnen-Command ist für diesen Typ gesperrt. |

Die statischen Navigationssymbole sind als `ArchiveIconButton` in der FXML deklariert. Einen solchen Button auf der Designfläche auswählen und unter **Declared FXML properties** den Namen aus `ArchiveIcons` in `symbol` sowie die Beschreibung in `accessibleText` ändern. Jede Eingabe mit Enter übernehmen, speichern und das Formular neu öffnen.

## Ordnersuche und Anzeigeprofile im IntelliJ-Designer prüfen

`FolderTab.fxml` im **Neitzel Designer** öffnen. **Form preview → Build and Refresh → Archivordner · Suche und Anzeigeprofile → Interactive preview** lädt zwei Dateien mit eigenem Volltextindex. „Archivbeleg“ findet beide, „Wareneingang“ nur den Lieferbrief. **Zur Fundstelle** zeigt bei einer ausgewählten Datei den Namen und den Suchausschnitt. Das Kontextmenü meldet bei **Verschieben …** die Schlüssel der ausgewählten Einträge. × leert die Filter, **Ordnersuche öffnen** blendet die Leiste wieder ein.

Über das Spaltenmenü **Dateityp** ausblenden, bei **Anzeigeprofil** einen Namen eingeben und mit der Speichertaste sichern. **Standard** und das gespeicherte Profil wechseln die Sichtbarkeit im selben Grid. Archiv, Profile und lokale Einstellungen liegen im temporären Verzeichnis der Beispielsitzung.

Unter **Bindings → Command bindings** lassen sich die Pfade der drei Profiltasten auswählen und ändern. Das Beispiel **Schreibgeschützte Anzeigeprofile** erlaubt die Verwaltung zur Ansicht sowie das lokale Zurücksetzen. Profilwahl, Speichern und Löschen erfordern ein beschreibbares Archiv.

**Archivordner · Mail- und Buchspalten** öffnet das gespeicherte Profil **Metadaten** mit zwei Nachrichten, einem EPUB und einer Textdatei. Unter **Bindings → DataGrid / Docking** lässt sich etwa die ID von `mailSent` ändern. Das erhaltene Zeilenattribut liefert weiterhin das Datum. Das Profil ordnet eine fehlende Spalten-ID anhand eines eindeutigen Zeilenattributs zu und übernimmt Breite und Sortierung. Die Liste unter **attribute** zeigt die bereits im Grid verwendeten Datenquellen. Weitere Attribute können eingegeben werden.

### Zeilenmenüs und Gruppenbeschriftungen

In `FolderRowMenu.fxml`, `TrashRowMenu.fxml` und `TrashFileMenu.fxml` den Menüeintrag unter **Form controls** auswählen und `text` ändern. Unter **Bindings → Command bindings** den Command-Pfad zuordnen. Nach Speichern und **Build and Refresh** die Einträge im Kontextmenü von **Suche und Anzeigeprofile** oder **Papierkorb · Drei Dateien** auslösen. Rechtsklick außerhalb der Ordnerauswahl wählt die angeklickte Zeile. Innerhalb einer Mehrfachauswahl öffnet **Öffnen** die angeklickte Datei, **Verschieben** verwendet die gesamte Auswahl.

Für Gruppenbeschriftungen in `FolderTab.fxml` unter **Bindings → DataGrid / Docking** die Spalte `folder` oder `type` und die Eigenschaft `groupLabels` wählen. Schlüssel und Titel mit **Set group label** übernehmen. **Archivordner · Gruppen nach Ordner und Dateityp** enthält die Pfade `/`, `Post`, `Post/Eingang` und `Post/Eingang West` sowie zwei Dateien ohne Endung. In der interaktiven Vorschau die Gruppierung umschalten und die Gruppen auf- und zuklappen.

## Import im IntelliJ-Designer prüfen

`ImportForm.fxml` im Neitzel Designer öffnen, **Form preview → Build and Refresh** ausführen und **Import · Namenskollision** wählen. In **Interactive preview** steht im Ordner „Belege“ der belegte Name `Rechnung.md`. **Freien Namen übernehmen** setzt `Rechnung (2).md` und blendet die Taste aus. **Import · Freier Name** erlaubt den Wechsel des Zielordners. **Import · Ablage läuft** zeigt das gesperrte Formular, nachdem der Entwurf eine gültige Importanforderung angenommen hat. Jedes Beispiel verwendet eigene temporäre Dateien.

**Dateiablage · Fehler und Wiederholung** öffnet über **Ablagedialog öffnen** den produktiven Dialog mit einem eigenen Beispielarchiv. Gib im Dialog einen freien Dateinamen und Tags ein und klicke **Ablegen**. Solange der Auftrag wartet, sind Ablegen, Abbrechen und Schließen gesperrt. **Quelldatei für Auftrag ausblenden** lässt den Import mit einem Dateifehler enden. Der Entwurf bleibt erhalten. Klicke erneut **Ablegen**, dann **Auftrag ausführen**. Die Vorschau stellt die Quelldatei wieder bereit und zeigt nach dem Schließen den Bestand mit dem hinzugekommenen Beleg.

## Dokument-Tabs im IntelliJ-Designer prüfen

Im Design-Tab von `ArchiveWindow.fxml` **Build and Refresh** ausführen. Unter **Form preview** das Beispiel **Archiver · HTML-Dokumenttabs** wählen und **Interactive preview** öffnen. Zwischen **Rechnung.html** und **Lieferschein.html** wechseln und bei den Tags jeweils **Be** eingeben. Aus demselben Beispielkatalog schlägt die Rechnung „Beleg geprüft“ vor, der Lieferschein „Beleg offen“. Der jeweils andere Tag ist bereits vergeben.

Im selben Archivfenster zeigt **Archiver · Lokale Bildfreigabe** den Medienbutton für jeden Dokumenttab. Bei der Rechnung bleibt er gesperrt. Beim Lieferschein steht der Zähler in der Statusleiste zunächst auf null. **Externe Medien laden** lädt das Belegbild von einem HTTP-Endpunkt auf dem eigenen Rechner. Erneutes Laden erhöht den Zähler ein weiteres Mal. Die Freigabe gehört zum Lieferschein. Die Beschriftung lässt sich in `HtmlDocument.fxml` unter **Form controls → HtmlViewer #article → mediaLoadText** ändern. Nach Speichern und **Build and Refresh** im Archivfenster übernimmt der Medienbutton den neuen zugänglichen Namen und Tooltip.

Für die Einzelvorschau `HtmlDocument.fxml` oder `DocumentDetails.fxml` direkt mit **Neitzel Designer** öffnen und **Form preview → Build and Refresh** wählen. Beide Formulare bieten Rechnung und Lieferschein an. In den Dokumentdetails zeigen zwei weitere Beispiele die Tags bei Schreibschutz und während eines laufenden Vorgangs. Bei „Be“ erscheint nur der noch nicht vergebene Belegtag. Nach dem Hinzufügen erscheint er als Chip, über × lässt er sich wieder entfernen.

Die Dokumentdetails verwenden für jeden vergebenen Tag die Component `DocumentTag.fxml`. In deren **Form controls** lässt sich **TagChip #chip** gestalten. Nach Speichern und erneutem Build der Dokumentdetails erscheint die Änderung an allen Chips. Der Schreibschutz blendet × aus. Während eines laufenden Vorgangs sind Eingabe und Chips gesperrt.


Das Beispiel verwendet die produktiven Ansichten [HtmlDocument.fxml](src/main/resources/de/neitzel/archiver/ui/HtmlDocument.fxml) und [DocumentDetails.fxml](src/main/resources/de/neitzel/archiver/ui/DocumentDetails.fxml). Die Provider liefern für NeitzelLib 1.0.13 verwaltete `ViewDependencies`. Die Beispieldateien liegen in einem temporären Verzeichnis, Tagänderungen gelten für die Vorschau-Sitzung.

Das Beispiel **HTML · Viewer-Zuordnung mit lokalen Medien** zeigt die Bildabrufe für Rechnung und Lieferschein getrennt. Einen zweiten HtmlViewer vor dem Medienbutton einfügen, damit seine `fx:id` beim Laden der FXML bereits verfügbar ist. Unter **Form controls** den **HtmlMediaButton** wählen, bei **viewer** das Ziel auswählen und **Set property** klicken. **Reset property** entfernt die Zuordnung. Das Beispiel liefert nur Bilder vom eigenen lokalen Server.

**Dokument-Tag · Entfernen und Sperrzustände** öffnet `DocumentTag.fxml` direkt mit dem Modelltext „Beleg offen“. **Schreibgeschützt** blendet × aus. **Beschäftigt** deaktiviert den Chip. Nach dem Zurückschalten entfernt × die Zuweisung aus der Vorschau.

**Archiver · HTML-Ladefehler und Wiederherstellung** öffnet in `ArchiveWindow.fxml` Rechnung und Lieferschein. In der Rechnung startet **Zu große HTML-Datei laden** einen lokalen Ladevorgang, der die 32-MiB-Grenze des Viewers überschreitet. **Gültige Rechnung laden** stellt die Anzeige wieder her. Die Bildfreigabe des Lieferscheins lässt sich vorher einschalten und beim Tabwechsel überprüfen.

## Dateien ablegen und zuordnen

- **Archiv → Datei importieren …** und **SingleFile-Datei übernehmen …** öffnen denselben Ablagedialog. Dort wählst du den Zielordner, prüfst den endgültigen Pfad und kannst Tags oder den Dateinamen ändern. **Ablegen** kopiert die Datei. Bei Namenskollisionen bietet Archiver einen freien Namen wie `Rechnung (2).pdf` an.
- **Bestand → Verschieben oder umbenennen …** behält Identität und Metadaten. **Kopie ablegen …** legt eine eigene Datei an. Tags aus der Quelle werden bei Kopie und Neuimport nicht übernommen.
- **Neu einlesen** erkennt eine externe Verschiebung automatisch, wenn der alte Pfad fehlt und genau eine neue bytegleiche Datei zuordenbar ist. Mehrdeutige Verschiebungen und geänderte Inhalte stehen unter **Bestand → Frühere Archiveinträge zuordnen …**. Tags und Leseposition lassen sich einzeln zuordnen. Bei geändertem Inhalt prüft die Leseansicht beim Öffnen, ob dieselbe Stelle eindeutig zu finden ist.

Die Vorschläge beim Import folgen den Namensregeln. Lokale KI-Ablagevorschläge sind zurückgestellt.

### Namensregeln bearbeiten

**Bestand → Namensregeln …** bearbeitet das Feld `namingRules` der `.config` für den gewählten Ordner. Ein leeres Editorfeld erbt die wirksamen Regeln des Elternordners. `null` oder `[]` schaltet sie ab. Eine eigene Liste ersetzt die geerbte Liste.

```json
[
  {
    "pattern": "Rechnung-(?<jahr>[0-9]{4})-(?<nummer>[0-9]+)",
    "name": "${jahr}_Rechnung_${nummer}",
    "folder": "${jahr}"
  }
]
```

Archiver prüft das ursprüngliche `Rechnung-2026-4711.pdf` ohne Endung gegen die Regeln in der angegebenen Reihenfolge. Die erste passende Regel kann einmal einen vorhandenen Unterordner wie `2026` vorschlagen. Der endgültige Ordner bestimmt den Namensvorschlag. Die Endung bleibt erhalten. Du kannst den Unterordnervorschlag im Dialog abschalten und einen Dateinamen selbst eingeben.

## Ordnerregeln

Archiver liest eine UTF-8-JSON-Datei namens `.config` direkt im jeweiligen Ordner.

```json
{
  "type": "general",
  "description": "Rechnungen und Belege",
  "base": "none",
  "add": ["pdf", "md"],
  "remove": []
}
```

- `base` ist `inherit`, `all` oder `none`. An der Wurzel erlaubt die Ausgangsliste standardmäßig alle Endungen. Unterordner erben standardmäßig die wirksame Liste des Elternordners.
- `add` und `remove` enthalten Dateiendungen. Groß- und Kleinschreibung sowie ein führender Punkt sind beim Einlesen unerheblich. Wenn dieselbe Endung in beiden Listen steht, greift `remove`.
- `type: "mail"` beginnt einen Mail-Teilbaum. In diesem Teilbaum kann die wirksame Dateiliste höchstens EML enthalten. `type: "general"` in einem Nachkommen hebt diese Grenze nicht auf.
- Die Beschreibung gilt für den Ordner, in dem sie steht. Zusätzliche JSON-Felder bleiben beim Bearbeiten im Dialog erhalten.
- `hiddenFiles` enthält einen Java-RegEx für vollständige Dateinamen. Die **Ordnerkonfiguration** im Baum bearbeitet ihn. Er gilt zusätzlich zu den Ausdrücken der Elternordner und zu **Archiv → Einstellungen → Versteckte Dateien**. Dort ist `\.DS_Store` vorgegeben. Ein leeres Feld deaktiviert den jeweiligen Ausdruck. Ausgeblendete Dateien bleiben im Katalog.

## Bauen und starten

Der Paketbuild verwendet JDK 25 mit aktuellem Wartungsstand und JavaFX 27.0.1.1. Die Version der OpenJFX-Module ist unabhängig vom eingebundenen NeitzelLib-Release im POM festgelegt.

Mit einem vollständigen JDK 25 auf dem Zielbetriebssystem bauen. Maven bezieht NeitzelLib 1.0.13 aus der Gitea-Maven-Registry. Unter Windows heißt der Maven-Wrapper `mvnw.cmd`. Der folgende Befehl baut und prüft Archiver im Projektverzeichnis.

```sh
./mvnw verify
./mvnw javafx:run
```

Beim Aufruf von `verify` führt Maven Failsafe die Importdialog-Tests mit Glass Headless aus. Die Ergebnisse stehen in `target/failsafe-reports`. Auch die UI-Tests der vorhergehenden Surefire-Phase laufen headless.

Der Build erzeugt ein startfähiges Desktop-Image unter `target/app`. Auf macOS heißt es `Archiver.app`. Der Starter akzeptiert optional den Pfad eines Archivverzeichnisses, zusammen mit `--read-only` für schreibgeschütztes Öffnen. `-Djpackage.skip=true` überspringt das Paketieren.

Ein SingleFile-Export kann auch beim Start übergeben werden. Ohne angegebenes Archiv fragt Archiver nach dem Archivordner.

```sh
Archiver --singlefile /Pfad/Seite.html /Pfad/Archiv
```

## Lizenz

Dieses Projekt steht unter der [MIT-Lizenz](LICENSE).
