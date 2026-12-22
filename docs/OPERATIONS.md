# Archiver · Betrieb und Fehlerbehebung

[Benutzerhandbuch](USER_GUIDE.md) · [Entwicklung](DEVELOPMENT.md) · [Spezifikation](SPECIFICATION.md) · [Prüfbewertung](VERIFICATION.md) · [Übersicht](README.md)

Wählen Sie den betroffenen Arbeitsablauf. Prüfen Sie vor der Wiederholung eines Schreibvorgangs zuerst den gespeicherten Zustand.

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
<!-- doc: id=start.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: OPEN-01 OPEN-02 OPEN-03 OPEN-04 -->

Prüfe bei einer unerwartet leeren Liste zuerst Fenster, Ordner und Fortschritt. **Neu einlesen** wiederholt eine abgebrochene Erfassung. Schließe die Sitzung vor dem Kopieren der Daten. Bereits begonnene Schreibarbeiten dürfen auslaufen. Wenn ein fremdes `archiver.sqlite` oder eine ungültige `.config` gemeldet wird, sichere den Ordner unverändert und kläre seine Herkunft.

## Ordnergrenzen und Sichtbarkeit
<!-- doc: id=rules.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: FOLDER-01 FOLDER-02 -->

Bewahre lokale `.config`-Dateien beim Umzug auf. Bearbeite immer den Ordner, dessen Regeln du ändern willst. Bei unerwarteten Verstößen prüfe auch die Elternordner. Isoliere ungültige JSON-Werte auf einer Kopie, beseitige den Syntaxfehler und lies die Kopie erneut ein. Prüfe vor dem Übernehmen auch fremde Zusatzfelder.

## Import und SingleFile
<!-- doc: id=import.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: IMPORT-01 IMPORT-02 IMPORT-03 -->

Bei einer Fehlermeldung prüfe, ob die Quelldatei noch lesbar und der Platz am Ziel noch frei ist. Erhalte den Entwurf und wiederhole die Ablage nach Korrektur. Bei unterbrochener Bestandsprüfung wähle **Neu einlesen**. Kontrolliere zuerst, ob der Beleg bereits existiert. Eine erneute erfolgreiche Ablage erzeugt eine weitere Identität.

## Identität, Tags und Dateiaktionen
<!-- doc: id=identity.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: ENTRY-01 ENTRY-02 ENTRY-03 ENTRY-04 ENTRY-05 ENTRY-06 -->

Ein belegtes Ziel, ein Unterordner des verschobenen Ordners oder eine unzulässige Endung kann die gesamte Aktion verhindern. Prüfe die vollständige Auswahl auf [gebundene E-Mails](USER_GUIDE.md#lokale-mailkonten-und-serverabgleich). Trenne unabhängige Einträge, korrigiere den Zielort und aktualisiere danach die Ansicht. Entferne keine Bindungen manuell aus SQLite.

## Papierkorb und Wiederanlauf
<!-- doc: id=trash.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: TRASH-01 TRASH-02 TRASH-03 TRASH-04 -->

Nach einem Abbruch sichere die geschlossene Archivwurzel einschließlich versteckter Dateien. Öffne eine vollständige Arbeitskopie beschreibbar, um offene Operationen abzuschließen. Beachte, dass damit auch bestätigte endgültige Löschungen erneut versucht werden. Kontrolliere die Fehlerliste und vergleiche Ziel, Originalpfad und Inhalte. Ändere `.Trash` und Journal niemals unabhängig voneinander.

## Suche, Filter und Anzeigeprofile
<!-- doc: id=search.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: FIND-01 FIND-02 FIND-03 -->

Warte das Ende des Scans ab. Prüfe Suchbereich und Filter in einem neuen Tab. Nutze bei externen Änderungen **Neu einlesen** und bei veralteten Fundstellen **Volltextindex neu aufbauen**. Belasse `archiver.sqlite` im Archiv, denn dort liegen auch die individuellen Daten. Eine Datei ohne extrahierbare Textschicht erhält durch den Neuaufbau keine Texterkennung.

## Lesen und Navigieren
<!-- doc: id=reading.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: READ-01 READ-02 READ-03 -->

Schreibgeschützte Sitzungen speichern Fortschritt im lokalen Profil. Öffne später dieselbe Archivfassung beschreibbar. Abweichende Inhalte und ein anderer Archivort können die Zuordnung verhindern. Wenn der frühere Absatz mehrfach vorkommt, suche die Stelle anhand des Kontexts und setze sie durch Lesen neu. Behandle Hinweise auf fehlende Positionen getrennt von PDF-Ladefehlern.

## Text, HTML und Anhänge
<!-- doc: id=preview.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: VIEW-01 VIEW-02 VIEW-03 VIEW-04 VIEW-05 -->

Vergleiche bei fehlenden Bildern das Original mit der Vorschau. Platzhalter im gespeicherten Export enthalten unter Umständen keine Bilddaten. Eine fehlende Basisadresse verhindert das Auflösen relativer URLs. Bei beschädigter Kodierung oder einem abgeschnittenen Text prüfe zunächst die Originalgröße und nutze bei Bedarf einen geeigneten externen Leser.

## Lokale Mailkonten und Serverabgleich
<!-- doc: id=mail.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: MAIL-01 MAIL-02 MAIL-03 MAIL-04 MAIL-05 -->

Bei abgebrochenem Abruf kontrolliere die bereits vorhandenen Nachrichten, korrigiere die Ursache und wiederhole den Abruf ohne Löschen. Ändere gebundene EML-Dateien nicht außerhalb der Anwendung. Nach einem Umzug prüfe zuerst das Archiv offline, dann Standort, Serverprofil und Verfügbarkeit der Zugangsdaten. Alte MailArchive-Konfigurationen richten keine neuen Konten automatisch ein.

## Aufbewahrung und Serverlöschung
<!-- doc: id=retention.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: KEEP-01 KEEP-02 KEEP-03 KEEP-04 KEEP-05 -->

Bei einem Verbindungsabbruch ist die Bestätigung des Servers möglicherweise verloren. Kontrolliere lokalen Bestand, aktuellen Serverstatus und Bericht vor einem weiteren Lauf. Verzichte bei nicht nachvollziehbaren Änderungen auf Löschungen. Ein aus einer Sicherung zurückgespieltes Archiv darf erst nach erneuter Prüfung und separater Freigabe verwendet werden.

## Designer und Buildinformationen
<!-- doc: id=preview-tools.troubleshooting kind=troubleshooting audience=operator -->
<!-- relates: TOOLS-01 TOOLS-02 TOOLS-03 -->

Prüfe bei einer leeren Beispielauswahl den Kontext `archiver`, JDK 25 und den Pfad der lokalen Worker. Rechnerabhängige Einstellungen bleiben im ignorierten Designer-Verzeichnis. Wiederhole die Prüfung nach einem Neuaufbau und baue das Desktop-Image ohne Vorschauprofil. Weitere Szenarien stehen in der [Designer-Anleitung](../README.md#neitzel-designer-einrichten).
