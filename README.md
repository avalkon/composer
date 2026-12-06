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
- Recover unsaved work, maintain rotating backups and customize the workspace.

## First run

1. Install or extract the portable application and launch Composer.
2. Use **Transport > Set up LOTRO SoundFont** to install the verified SoundFont
   pulled directly from releases. General MIDI preview works without the SoundFont,
   but wouldn't that kind of defeat the whole point of the program?
4. Choose **Project > Open example composition** to explore an original example.
5. Read the [user manual (PDF)](studio-resources/docs/Composer-User-Manual.pdf)
   or the [web-readable manual](docs/Composer-User-Manual.md).

The SoundFont is a separate 248.7 MB download and is installed in your user
directory, not the application folder. Existing compatible SoundFonts are preserved.

## Documentation and support

- [Installation and qualification guide](packaging/DESKTOP-TEST-GUIDE.md)
- [Building native packages](packaging/BUILD-PACKAGES.md)
- [Report a problem](https://github.com/avalkon/composer/issues): include the
  Composer version, operating system, selected sound mode and reproducible steps.
  Avoid sharing private logs, in some cases the music file the issue occurred with
  is helpful to include.  

## License and credits

Composer-specific code and documentation are available under the [MIT license](LICENSE).
Existing upstream and dependency licenses remain in effect.

Composer uses the [Maestro/ABC Player](https://github.com/NikolaiVChr/maestro) engine, originally created by
Ben Howell (Digero of Landroval), with further development by Aifel of Meriadoc,
Elamond of Peregrin and other contributors. See [the upstream MIT notice](LICENSE-Maestro.txt)
and [third-party notices](packaging/THIRD-PARTY-NOTICES.txt). The optional LOTRO
instrument recordings are credited to Standing Stone Games. Composer is an
independent community project, not an official LOTRO product.
