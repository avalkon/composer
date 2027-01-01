## Composer 0.16.0 — Audio Recording and Audio-to-MIDI

Composer is a desktop music workstation for writing, arranging and exporting music for The Lord of the Rings Online. Version 0.16.0 lets you record a performance, review individual takes and turn the parts you like into editable MIDI for your LOTRO arrangement.

### Features

- Record audio and MIDI in the same pass. Use punch recording and take lanes to compare performances, then keep the sections you want.
- Turn an existing WAV file or a recorded clip into MIDI. Open **Transport → Recording → Translate…** or choose **Translate** on a clip. Preview the notes before adding them to your arrangement.
- Try **Basic Pitch (ONNX, latest)** for offline transcription. Composer includes the model and runtime. No Python installation or separate model download is needed.
- Use experimental live audio-to-MIDI input for guitar, bass and voice. Check the detected pitches and timing before exporting, especially for chords and sustained notes.
- Use **Collect Project Audio…** to make a portable copy of a project with its recordings before moving it to another computer.

Back up your existing projects before upgrading. Keep recorded audio with the project when transferring or archiving your work.

### Downloads

| Platform | Installer | Portable |
| --- | --- | --- |
| Ubuntu/Debian Linux x64 | [DEB](https://github.com/avalkon/composer/releases/download/v0.16.0/Composer-0.16.0-linux-x86_64.deb) | [tar.gz](https://github.com/avalkon/composer/releases/download/v0.16.0/Composer-0.16.0-linux-x86_64.tar.gz) |
| Windows 11 x64 | [MSI](https://github.com/avalkon/composer/releases/download/v0.16.0/Composer-0.16.0-win32-AMD64.msi) | [ZIP](https://github.com/avalkon/composer/releases/download/v0.16.0/Composer-0.16.0-win32-AMD64.zip) |

All four packages include Java. For a portable installation, extract the entire archive and run `Composer/bin/Composer` on Linux or `Composer/Composer.exe` on Windows.

Windows packages are unsigned. Check the [SHA-256 checksums](https://github.com/avalkon/composer/releases/download/v0.16.0/SHA256SUMS.txt) before installation.

### LOTRO SoundFont

Already using the V2 SoundFont from Composer 0.15.0? You can keep it. On a new installation, choose **Transport → Set up LOTRO SoundFont** to download and verify the instrument bank. You can also [download LotroInstruments.sf2](https://github.com/avalkon/composer/releases/download/v0.16.0/LotroInstruments.sf2) for manual setup. General MIDI playback works without it.

### Documentation

Open the user manual from **Help** or [download the PDF](https://github.com/avalkon/composer/releases/download/v0.16.0/Composer-User-Manual.pdf).

### License and credits

Composer is distributed under the MIT license and retains the original Maestro license and acknowledgments. Developed by Sinduriel of Sting, building on Maestro by Ben Howell (Digero of Landroval) and contributions from Aifel of Meriadoc, Elamond of Peregrin and others.

Offline transcription uses Spotify’s Basic Pitch and Microsoft’s ONNX Runtime. See the [third-party notices](https://github.com/avalkon/composer/blob/v0.16.0/packaging/THIRD-PARTY-NOTICES.txt).

LOTRO instrument recordings are credited to Standing Stone Games. Composer is an independent community project and is not an official LOTRO product.

Please [report reproducible issues](https://github.com/avalkon/composer/issues) with your Composer version, operating system and steps to reproduce the problem.
