<p align="center">
<img src="https://img.shields.io/github/downloads/avalkon/composer/total?label=Downloads" alt="Downloads" />
 <img src="https://img.shields.io/badge/Windows-supported-0078D6?logo=windows&logoColor=white" alt="Windows" />
  <img src="https://img.shields.io/badge/Linux-supported-FCC624?logo=linux&logoColor=white" alt="Linux" />
</p>

# Composer — music composition for LOTRO

Composer is a standalone desktop music composition and sequencing application
for The Lord of the Rings Online, developed by Sinduriel of Sting. Write and
arrange multi-track songs with a piano roll, audition your arrangements,
and export compatible ABC parts for in-game performance.

![Composer arrangement and piano roll](studio-preview.png)

## Get Composer

See [Releases](https://github.com/avalkon/composer/releases)
for the packages, checksums and release notes matching your operating system.

| Platform | Download |
| --- | --- |
| Debian/Ubuntu Linux (x64) | DEB installer or portable tar.gz |
| Windows 11 (x64) | MSI installer or portable ZIP |
| macOS | Not yet officially supported; desktop qualification is pending |

Native packages include a Java runtime. You do not need to install Java. 
Download only from the official release page. Verify the published
checksum, and do not override OS security warnings.

If you are interested in testing the Mac build, please let me know!

## Features

<<<<<<< HEAD
- Arrange clips and edit notes, velocities, automation and tempo.
- Import MIDI, ABC and legacy Maestro/Studio projects; save compositions as
  `.cmpsr` files without modifying the original import.
- Audition with General MIDI or the optional LOTRO SoundFont. Export ABC,
  MIDI and WAV; review instrument/part warnings before performing in game, 
  verify abcs in abcplayer directly from the menu.
- Connect MIDI keyboards and control surfaces, learn controls, save per-device
  mappings, manage banks and restore a saved surface when its device ID changes.
=======
- Arrange clips and edit notes, velocities, automations and tempo.
- Import MIDI, ABC and legacy Maestro projects; save compositions as
  `.cmpsr` files without modifying the original import. Saving also does
  not require the original midi to be available.
- Audition with General MIDI or the LotRO SoundFont. Export ABC,
  MIDI and WAV regardless of the origin(yes, that means you can convert abc>midi);
  review instrument/part warnings before performing in game, verify abcs in abcplayer
  directly from the menu.
- Connect MIDI keyboards, control surfaces, and other midi controllers; learn controls,
  save per-device mappings, manage banks and restore a saved surface when its device ID changes.
>>>>>>> f52316a49be0fc2863753a17b3da39492f811c84
- Recover unsaved work, maintain rotating backups and customize the workspace.
- Record audio and MIDI in the same pass. Use punch recording and take lanes to compare performances, then keep the sections you want.
- Turn an existing WAV file or a recorded clip into MIDI. Open **Transport → Recording → Translate…** or choose **Translate** on a clip. Preview the notes before adding them to your arrangement.
- Try **Basic Pitch (ONNX, latest)** for offline transcription. Composer includes the model and runtime. No Python installation or separate model download is needed.
- Use experimental live audio-to-MIDI input for guitar, bass and voice. Check the detected pitches and timing before exporting, especially for chords and sustained notes.
- Use **Collect Project Audio…** to make a portable copy of a project with its recordings before moving it to another computer.

Back up your existing projects before upgrading. Keep recorded audio with the project when transferring or archiving your work.

## First run

1. Install or extract the portable application and launch Composer.
2. Use **Transport > Set up LOTRO SoundFont** to install the verified SoundFont
   pulled directly from releases. General MIDI preview works without the SoundFont,
   but wouldn't that kind of defeat the whole point of the program?
4. Choose **Project > Open example composition** to explore an original example.
5. Read the [user manual (PDF)](studio-resources/docs/Composer-User-Manual.pdf)
   or the [web-readable manual](docs/Composer-User-Manual.md).

The SoundFont is a separate 248.7 MB download and is installed in your user
<<<<<<< HEAD
directory, not the application folder. Existing compatible soundfonts are retained.
=======
directory, not the application folder. Existing compatible SoundFonts are preserved.
>>>>>>> f52316a49be0fc2863753a17b3da39492f811c84

## Documentation and support

- [Installation and qualification guide](packaging/DESKTOP-TEST-GUIDE.md)
- [Building native packages](packaging/BUILD-PACKAGES.md)
- [Report a problem](https://github.com/avalkon/composer/issues): include the
  Composer version, operating system, selected sound mode and reproducible steps.
<<<<<<< HEAD
  Avoid sharing private logs, in some cases the music file the issue occurred with is 
  helpful to include.
=======
  Avoid sharing private logs, in some cases the music file the issue occurred with
  is helpful to include.  
>>>>>>> f52316a49be0fc2863753a17b3da39492f811c84

## License and credits

Composer-specific code and documentation are available under the [MIT license](LICENSE).
Existing upstream and dependency licenses remain in effect.

Composer uses the [Maestro/ABC Player](https://github.com/NikolaiVChr/maestro) engine, originally created by
Ben Howell (Digero of Landroval), with further development by Aifel of Meriadoc,
Elamond of Peregrin and other contributors. See [the upstream MIT notice](LICENSE-Maestro.txt)
and [third-party notices](packaging/THIRD-PARTY-NOTICES.txt). The optional LOTRO
instrument recordings are credited to Standing Stone Games. Composer is an
independent community project, not an official LOTRO product.
