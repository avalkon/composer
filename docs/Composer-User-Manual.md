# Composer User Manual

Version 0.16.0 · Development preview · January 2027

MIDI and audio recording • Piano-roll editing • LOTRO ABC

By Sinduriel of The Feral Housewives (Sting)

**About this edition.** This guide covers the development build of Composer. If you’re using version 0.15, some of the recording and translation tools described here will be missing. Check **Help > About Composer** for your version.

**Credits.** Composer builds on Maestro and ABC Player by Digero of Landroval, with further work by Aifel of Meriadoc, Elamond of Peregrin, Asgloin of Meriadoc and Karloman. LOTRO instrument names and samples are credited to Standing Stone Games.

## About this guide

New to Composer? Start with the example song in [chapter 1](#1-your-first-lotro-arrangement). To bring in a MIDI or ABC file, turn to [chapter 4](#4-importing-midi-abc-and-maestro-projects). For a keyboard, drum pad or live instrument, start in [chapter 14](#14-connecting-and-routing-instruments). If you already have a WAV recording, go straight to [chapter 19](#19-translating-audio-to-midi).

Menu paths appear in **bold**. For **Ctrl+S**, hold Ctrl and press S.

## Contents

- [1: Your first LOTRO arrangement](#1-your-first-lotro-arrangement)
- [2: Installation and first run](#2-installation-and-first-run)
- [3: The main window](#3-the-main-window)
- [4: Importing MIDI, ABC and Maestro projects](#4-importing-midi-abc-and-maestro-projects)
- [5: Arranging tracks and clips](#5-arranging-tracks-and-clips)
- [6: Entering and editing notes](#6-entering-and-editing-notes)
- [7: Editing more than one part](#7-editing-more-than-one-part)
- [8: Snap, tempo and meter](#8-snap-tempo-and-meter)
- [9: Playback, markers and time ranges](#9-playback-markers-and-time-ranges)
- [10: Chords, scales and phrases](#10-chords-scales-and-phrases)
- [11: Timing and dynamics](#11-timing-and-dynamics)
- [12: The Mixer Console](#12-the-mixer-console)
- [13: Automation](#13-automation)
- [14: Connecting and routing instruments](#14-connecting-and-routing-instruments)
- [15: Recording MIDI and punching in](#15-recording-midi-and-punching-in)
- [16: Drum pads and percussion](#16-drum-pads-and-percussion)
- [17: Recording guitar, bass or voice](#17-recording-guitar-bass-or-voice)
- [18: Editing audio takes](#18-editing-audio-takes)
- [19: Translating audio to MIDI](#19-translating-audio-to-midi)
- [20: MIDI control surfaces](#20-midi-control-surfaces)
- [21: Finding LOTRO problems](#21-finding-lotro-problems)
- [22: Previewing and exporting LOTRO ABC](#22-previewing-and-exporting-lotro-abc)
- [23: MIDI, WAV and playback timing](#23-midi-wav-and-playback-timing)
- [24: Saving, moving and recovering projects](#24-saving-moving-and-recovering-projects)
- [25: Troubleshooting](#25-troubleshooting)
- [Appendix A. Default shortcuts](#appendix-a-default-shortcuts)
- [Appendix B. LOTRO instrument ranges](#appendix-b-lotro-instrument-ranges)
- [Appendix C. Files and musical terms](#appendix-c-files-and-musical-terms)
- [Appendix D. Control surface reference](#appendix-d-control-surface-reference)
- [Appendix E. Running a development build](#appendix-e-running-a-development-build)

## 1: Your first LOTRO arrangement

The included example, **Lanterns at dusk**, has four tracks and two sections. Try a different instrument on the Lute track and compare the result with the full ensemble. No MIDI keyboard is needed.

### Listen to one part

1. Choose **Project > Open example composition**. Press **Space** to start playback. Press it again to pause.
2. In **Tracks**, select **Opening** on the **Lute** track. Its notes appear in the **Piano Roll**. Click **Home** on the toolbar to return to the first measure.
3. Click the **S** button on the Lute strip and press **Space**. You should hear the lute alone. If the song is silent, try the sound check in [chapter 2](#2-installation-and-first-run).

### Make a change you can hear

1. Pause, then choose a different instrument in the **LOTRO** list above the roll. Try **Basic Lute** and **Basic Harp** with the installed LOTRO sounds. Play the same passage after each change.
2. Drag the right end of one note to shorten it. If the sound rings on, try the same edit with **Basic Bassoon**. A plucked string can keep sounding after the written note ends.
3. Press **Ctrl+Z** to undo the last edit. Turn off **S** and listen to the part with the rest of the arrangement.

### Save the project and test the ABC

1. Choose **Project > Save as…** and give your copy a name such as **FirstSong.cmpsr**. Keep this file for future edits.
2. Open the **LOTRO** tab. Select a warning, if present, and click **Go to warning**. [Chapter 21](#21-finding-lotro-problems) explains how to correct each kind.
3. Choose **Project > Preview in ABC Player**. Read any conversion warnings and listen to the passage you changed.
4. Choose **Project > Export LOTRO ABC…** and save a new .abc file. Open the saved file in ABC Player for a final check.

### Starting with a blank song

Choose **Project > New composition** and select the starter clip. Follow [chapter 6](#6-entering-and-editing-notes) to draw notes. To add an accompaniment, click **+ Track**, choose a LOTRO instrument and enter notes in its new clip.

[Back to contents](#contents)

## 2: Installation and first run

### Start Composer

Use the package supplied for your system. Native packages include Java. The source build and developer archive have separate instructions in [appendix E](#appendix-e-running-a-development-build).

**Windows** Run the supplied installer and open Composer from Start. For a portable package, extract the entire folder before opening **Composer.exe**.

**Linux** Open the .deb in your package installer, or allow the AppImage to run as a program and open it. The Linux package name is **lotro-composer**.

**macOS** If you have a native app bundle, copy **Composer.app** to Applications. Keep the contents of the bundle together.

### Set up the LOTRO sounds

1. At first launch, follow the SoundFont prompt. If you skipped it, choose **Transport > SoundFonts > Set up LotRO SoundFont**.
2. Choose **Install existing SF2…** and select the complete **LotroInstruments.sf2** file. If your build offers **Download and install**, you can use that instead. Wait for verification to finish.
3. To work without the bank, choose **Use General MIDI**. You can switch later in **Transport > SoundFonts**.

### Check the sound

Open the example composition and press **Space**. Look for the installed LOTRO SoundFont in the footer. If the song is silent, try **Transport > SoundFonts > Use GM Synth**. If GM plays, check your SoundFont installation and switch back to **Use Installed LotRO SoundFont**.

### Read the status bar

Check the lower right of the window after you choose a sound source.

**LOTRO · installed SoundFont** confirms that Composer is using the LOTRO bank. **MIDI: no musical input** means there is no live instrument connected. You can still play a project, edit notes and export ABC.

To see playback levels, choose **Transport > Audio Meters > PCM Master Stereo Meter** and play the example. If L and R change but you hear nothing, check your system volume and playback device.

[Back to contents](#contents)

## 3: The main window

### Tracks

Each row holds one instrument’s clips. Click a clip to select it and move the playhead. To select another part at the same song time, click its track header. Click the ruler or empty lane space to seek.

### Piano Roll

Time runs from left to right and pitch rises from bottom to top. A note’s width shows its duration. The bars below show how strongly each note starts. The **GM** and **LOTRO** selectors set the sounds for the active track.

### Mixer Console and sidebar

The mixer strips follow the track order. Use **S** to listen to one part and **M** to silence one. In the sidebar, open **Stats** for counts and ranges, **Song Info** to edit credits, or **LOTRO** to inspect warnings.

### Arrange the window

Drag a divider to resize a pane or drag its header to change the order. The **+** and **−** controls expand or fold a section. Choose **Workspace > Restore all panes** to reopen folded panes. **Reset workspace layout** restores their original order and sizes.

[Back to contents](#contents)

## 4: Importing MIDI, ABC and Maestro projects

### Open a song or add it to the current one

1. Save any changes to the open composition. Choose **Project > Import MIDI / ABC…** and select the file. You can also drop a single file on an editing pane.
2. Read the import details. If Composer reports a controller or other event it could not keep, note the affected track so you can listen to it later.
3. Choose **New project** to work with the imported song on its own. Choose **Append tracks** to add parts to the current composition. Appended tracks follow the current song’s tempo and meter.
4. Open **Song Info**, check the title, composer and transcriber, and click **Apply song info**. Save a separate .cmpsr file.

### Check the instrument assignments

Solo each track in turn. A MIDI program suggests a possible LOTRO instrument, but the best choice depends on the part. A guitar accompaniment might suit a lute, while its melody may sound clearer on a fiddle. Check the playable range after every change.

A MIDI track can contain several channels. Composer can separate them into lanes, so the track count may differ from the source. Type 0 and Type 1 MIDI files with musical tick timing are supported. Composer accepts up to 64 tracks. If an import exceeds that limit, reduce the number of parts in the source application first.

### Bring over a Maestro project

1. Keep the original **.msx** and its source MIDI together. Choose **Project > Migrate Maestro MSX…** and locate the source if prompted.
2. Review the imported parts. Migration uses the arrangement produced by Maestro. Some internal editor settings cannot be carried over.
3. For a project based on an ABC file, export the edited ABC from Maestro and import that file into Composer. Compare the timing, instrument choices and dynamics before saving.

### Reopen a Composer song

Use **Project > Open Composer project…** for .cmpsr files and older .mstudio projects. Choose **Save as…** to keep the original when converting an older project.

[Back to contents](#contents)

## 5: Arranging tracks and clips

### Make a second section

Click **+ Track** to add an instrument with a starter clip. To create a clip later in the song, double-click an empty place in its lane. Right-click the clip and choose **Rename clip**. Drag a track number to reorder its lane and mixer strip together. Right-click the track header to rename or color it.

1. Drag a clip along the timeline to move it. Hold **Ctrl** while dragging to make an independent copy. You can edit the second verse without changing the first.
2. Place the playhead inside a clip and press **S** to split it. A note crossing the split now has two attacks. Listen for an unwanted second attack.
3. To join sections, select the earlier clip and choose **Clips > Merge with next clip**. Any silence between them stays in place.

### Resize, slip or stretch

**Shift+drag** near an edge to change the clip boundary. **Alt+drag** moves the notes inside the same boundaries. Choose **Clips > Stretch clip…** to change the timing of the notes and their lengths together.

### Move several parts together

**Ctrl+click** clips to add or remove them from the selection. **Shift+click** selects a range across time and tracks. Choose **Clips > Group selected clips…** to name a selection you want to use again.

Copy with **Ctrl+Shift+C**. Set the playhead and paste with **Ctrl+Shift+V**. Keep an original source track active to preserve the lane positions. Choosing another track shifts the group and may leave too few destination tracks.

[Back to contents](#contents)

## 6: Entering and editing notes

### Draw a short test phrase

1. Select a MIDI clip. In a 4/4 measure, set **Snap** to **1/4** and turn on **Draw**. Click the first grid line on a playable row, then click two more positions in that measure.
2. Drag a note up or down to change its pitch. Drag it sideways to change when it starts. Drag its right edge to change when it ends.
3. Click the ruler before the notes and press **Space**. To hear individual notes while editing, enable **Workspace > Audition individual notes while editing**.

### Select and change several notes

With **Draw** on, hold **Shift** and drag a box from empty space. Use **Ctrl+Shift+drag** to add another box or **Ctrl+click** to toggle a single note. With **Draw** off, drag empty space to select and use **F4+click** to place one note.

Drag a velocity bar to change the strength of an attack. With several notes selected, changing velocity shifts their values together, within the MIDI range of 1 to 127.

### Copy or remove notes

Press **Ctrl+C**, move the playhead inside the destination clip, then press **Ctrl+V**. Right-click a note to remove it immediately. Before pressing **Delete**, check that notes are selected. With no notes selected, you may delete the selected clip. **Ctrl+Z** reverses the edit.

[Back to contents](#contents)

## 7: Editing more than one part

### Line up a melody with an accompaniment

1. Select the melody clip. Click **Current part** to switch to **All parts**. The selected clip sets the time span. Other tracks appear if their clips overlap that span.
2. Choose **Parts**. Leave the melody **Editable**, set the accompaniment to **Ghost (read-only)** and choose **Hidden** for any parts you do not need. Click **OK**.
3. Move a melody note until its start lines up with the accompaniment. The ghost notes stay in place. To edit both parts, reopen **Parts…** and make the accompaniment editable.

If two notes share the same pitch and time, use **Shift+click** to cycle through them. Check the track color before dragging. **Edit > Fit visible note pitches** brings widely separated parts into view.

### Paste notes back onto their own tracks

Ordinary **Ctrl+V** puts the copied notes in the active clip. To keep a selection spread across the same instruments, use **Edit > Paste notes across original tracks**. The original tracks must still exist.

### Work across a clip boundary

In **Edit > Options… > Editing & meters**, enable **Show notes from adjacent selected clips in Current Part view**. Return to **Current part**, then select neighboring clips on the same track. The roll shows the combined span and marks the break. Each clip still owns its notes.

[Back to contents](#contents)

## 8: Snap, tempo and meter

### Choose a grid for the measure

**Snap** divides one measure into equal spaces. For four beats in 4/4, use **1/4** to place one note per beat. In 3/4, switch to **1/3** for the same result. The table shows the distance between grid lines.

| Snap | In 4/4 time | In 3/4 time |
| --- | --- | --- |
| 1/1 | One measure | One measure |
| 1/3 | One third of a measure | One quarter note |
| 1/4 | One quarter note | One dotted eighth note |
| 1/6 | Two thirds of a beat | One eighth note |
| 1/8 | One eighth note | One dotted sixteenth note |
| 1/12 | Three divisions per beat | Four divisions per beat |

### Change speed at a particular bar

The **BPM** box changes the initial tempo. To slow only the last section, click its first bar line and choose **Tempo @ cursor**. Enter the new BPM. Use **Transport > Tempo Map…** to find, edit or remove later changes.

### Start a new meter

Click the first beat of the new section and choose **Meter**. Set the upper and lower numbers. A change inside a measure ends that measure early. Open **Transport > Meter Map…** to check where each change falls.

For a passage that moves from 4/4 to 3/4, set **Snap** to **1/12** and look at the beat marks. The same twelve spaces now divide three beats instead of four. Zoom in with **Ctrl+wheel** if some grid lines are hidden.

### Before exporting ABC

Save the project with its original maps. Composer writes ABC with one tempo and one meter with a lower number of 4. For a song with changes, use the conversion options in [chapter 22](#22-previewing-and-exporting-lotro-abc). They apply to the export copy.

[Back to contents](#contents)

## 9: Playback, markers and time ranges

### Listen without losing your place

Click the time ruler at the start of the passage and press **Space**. Turn on **Follow** if you want the display to scroll with the playhead. Switch it off to keep a particular measure on screen while the music continues.

Drag along the ruler to find a precise position. If playback was running, it resumes when you release the mouse. **Home** on the toolbar returns to the beginning of the song.

### Practice a difficult entrance

1. Click the clip containing the entrance. Turn on **Loop clip**. If you need a short lead-in, include the preceding beats in the clip you are practicing.
2. Choose **Transport > Metronome**. Under **Transport > Count In…**, choose one or two bars. Press **Space** and listen for the first note against the click.
3. Stop and turn off **Loop clip** before recording. Set the recording count-in separately under **Transport > Recording > Recording Settings**. The click is omitted from exports.

### Mark a section for later

Press **M** at the current position to add a marker. Give it a useful name such as “Second verse” or “Check bass entry”. Open **Markers…** on the arrangement toolbar to find it later. **Transport > Navigation** includes commands to jump between markers and bar starts.

### Select a passage by time

**Shift+drag** across the arrangement ruler to mark a range without moving the playhead. For exact boundaries, use **Transport > Recording > Set Time Range**. You can use this range for a punch recording or for editing.

**Edit > Select notes in time range** selects notes that intersect the range. Deleting those selected notes can remove the whole notes, including portions outside it.

**Clips > Erase selected track time range…** removes only the portion inside the range on the selected track. Listen across both edges to check for a new attack where a note resumes. Choose **Transport > Clear Time Range** when finished.

[Back to contents](#contents)

## 10: Chords, scales and phrases

### Try a four-bar accompaniment

1. Select a melodic track and put the playhead at a bar line in an empty section. Choose **Compose > Insert chord progression**.
2. Choose a key and the major scale. Enter **1 4 5 1** under **Scale degrees (editable)**. Choose **Block chord** and **1 bar** per chord. Leave **Use inversions for close voice leading** checked.
3. Click **OK**. Composer creates a clip at the next matching chord boundary. Play it once. Undo and try **Arpeggio up** to hear the chord tones one at a time.

To add just one chord, place the playhead inside a clip and use **Compose > Insert chord at cursor**. If the voicing exceeds the instrument’s range, try a lower root or another inversion.

### Keep a melody in key

**Compose > Scale guide…** highlights pitches without changing the music. **Fit pitches to scale…** moves selected notes to nearby playable scale tones. Select the passage first so you can keep any intentional accidentals elsewhere.

### Reuse a rhythm or melody

**Compose > Save clip as phrase…** keeps the rests at either end. **Save selected notes as phrase…** trims the phrase to the selected notes on one track. Save it with the project or in your personal library for other songs.

Set the playhead, choose **Compose > Phrase library…**, then search, preview and insert the phrase. Use **Insert at cursor…** to set the repeat count. Include a final rest if the next copy should start on the beat.

[Back to contents](#contents)

## 11: Timing and dynamics

### Tighten a hit without moving it to the beat

Suppose the kick, hi-hat and snare were meant to sound together. They start at 100, 106 and 112 milliseconds. Aligning them puts all three at about 106 ms, keeping the feel of the performance.

1. Select the notes in the roll. Choose **Edit > Align nearby attacks**. With no notes selected, the command works on the current clip or displayed clips.
2. Start with a **20 ms** window. It measures the full spread from the first attack to the last. For notes selected on different tracks, check **Align across selected tracks** if they belong together.
3. Read the preview count before choosing **OK**. Listen once. If a strum has lost its shape, undo and use a smaller window or a narrower selection.

Repeated pitches on one track start a new group. Lengths and velocities stay the same. Clip edges and nearby notes can prevent a group from moving.

### Move notes to the grid

Set **Snap** first, then use **Edit > Quantize selection / clip** for starts that should fall on the grid. To introduce swing, use **Compose > Swing grid attacks…** on evenly spaced subdivisions.

### Shape a phrase

In **Compose**, use **Velocity ramp…** for a gradual change in strength or **Gate note lengths…** to change how long notes last. **Humanize notes…** can vary the strength without moving the starts. Set timing variation to zero if close attacks already produce warnings.

[Back to contents](#contents)

## 12: The Mixer Console

### Balance the parts

Play a full section. Lower the accompaniment until the melody comes through. Click **S** to isolate a track or **M** to mute it. These choices also affect exports, so clear any temporary solos before saving the final mix.

Drag the pan knob vertically to move a part left or right. Double-click to center it. To adjust several levels together, choose **Tracks > Create mixer bus…**, then **Assign track to bus…** for each member. The bus controls their combined level, mute and solo.

### Check the fader mode before you move it

**LEVEL** adjusts track volume without changing written note velocities. Use it when a whole part needs to sit higher or lower in the mix.

**REL** scales the velocities written into the notes. Quiet notes stay softer than strong ones. Watch the velocity bars while moving the fader, then use **Ctrl+Z** to undo the gesture if necessary. Master REL also affects muted tracks.

Click the mode on a strip to switch it. **All REL** or **All LEVEL** on the master strip changes all track faders. The master fader keeps its own mode.

### Choose what the meters show

Under **Transport > Audio Meters**, **Velocity** shows MIDI attacks. **PCM Master Stereo Meter** shows the synthesized stereo output. **PCM Per-Track+Master Meters** adds separate readings for up to 16 tracks. For larger songs, choose master metering or velocity.

[Back to contents](#contents)

## 13: Automation

### Draw a fade

1. Select a track, show **Automation** beside the instrument selectors and choose **Volume CC7**. In **All parts**, check the target track above the lane.
2. Click at the start of the fade to set the starting level. Add a lower point at its end. Choose **Linear** for a steady fade, **Smooth (S-curve)** for a gradual start and finish, or **Step** for an abrupt change.
3. Drag points to adjust time and value. Right-click a point to remove it. Play across the fade in **Read** mode. The curve stays at its song position when you move a clip.

### Record a fader move

Stop, turn off **Loop clip** and choose **Transport > Automation Mode > Touch**. The track’s **R** changes to **A**. Arm only the track you want to change, start playback and move its LEVEL fader. Release it, stop and return to **Read**. Listen and undo the pass if needed.

**Touch** writes while you move or hold a control. **Latch** keeps the last value until you stop. **Write** can overwrite an armed lane from the start of playback. Hiding the automation controls leaves the selected mode active.

### Apply the same move to several parts

Right-click the leader track and choose **Automation followers**. Select the tracks that should receive future writes. Copy existing curves only if you want to replace matching lanes. For all tracks, use **Master** mode and arm **A** on the master strip before moving its fader.

[Back to contents](#contents)

## 14: Connecting and routing instruments

### Add a musical input

1. Connect the keyboard or pad and stop playback. Click **MIDI in** or choose **Transport > Devices > Manage Instruments**.
2. Click **Add**. Choose **Hardware MIDI** for a keyboard or **MIDI drum pad** for a kit. Select the input that carries the notes. For a guitar or microphone, see [chapter 17](#17-recording-guitar-bass-or-voice).
3. If you have already set up this instrument and its port has changed, select it and use **Edit / reconnect**. This keeps its assigned routes and latency settings.

### Send each input to the right track

Open **Transport > Devices > MIDI Recording Routes**. Check **R arm** for the destinations you want to record. Use **Edit inputs…** on each row, choose a source and channel, then click **Add input / channel**. Confirm both dialogs.

For a keyboard and pads, route the keyboard to the melody track and the pad to a **Basic Drum** track. Play each separately. If both arrive on the melody track, check for a broad **Any / Omni** rule. **Omni** accepts every channel from the chosen source.

### Record layers

To play two instruments with the same keys, give both tracks the same input and channel and arm both. To separate the two halves of a split keyboard, configure different transmit channels on the keyboard and match each route to its own channel. Save the project to keep the routes and arm states.

[Back to contents](#contents)

## 15: Recording MIDI and punching in

### Make a first take

1. Check **Transport > Automation Mode > Read**. A track should show **R** for note recording. If it shows **A**, you are set up to write automation.
2. Arm the destination track or tracks. Set the playhead just before the passage. Choose **Transport > Recording > Recording Settings**.
3. Choose **Overdub** to keep existing notes. Set **Recording count-in (bars)** and leave punch off for this first take. Press **Record**, play a short phrase, then press **Stop**.
4. Select the new clip and listen. Note starts retain the timing of the performance. You can undo the take, edit a few notes or quantize just the passage that needs it.

### Replace two bars

Save a copy first. On a MIDI-only destination, **Replace** clears existing material inside the recorded interval, even where you play rests. Disarm any tracks you want to leave untouched.

1. **Shift+drag** the arrangement ruler from the start of the first bar to the start of the bar after the repair. For example, select from bar 5 to bar 7 to replace bars 5 and 6.
2. Choose **Transport > Recording > Toggle Punch Recording** to turn punch on. In **Recording Settings…**, select **Replace** and verify that punch is checked.
3. Start before the repair so you can hear the lead-in. Play through the end of the range and stop. Notes held across punch-out end at the boundary.
4. Listen from one bar before the repair to one bar after it. Return to **Overdub** and clear the time range before your next ordinary take.

### Correct a consistent offset

Record a few evenly spaced taps against the metronome. If they all land about 30 ms late, choose **Transport > Recording > Input Latency…**, select that input and try a positive **30 ms** offset. A negative value moves recorded notes later.

Retest before adjusting again. An offset shifts the whole take. If only some attacks are late, edit those notes individually. Raw audio has a separate correction in [chapter 17](#17-recording-guitar-bass-or-voice).

### Record keyboard expression

In **Recording Settings…**, enable **Record keyboard controllers in automation modes** to capture controller movements, pitch bend or channel pressure. Choose the controller lane, switch to **Touch** and arm the selected track with **A**. Record the expression pass separately, then return to **Read** for notes.

[Back to contents](#contents)

## 16: Drum pads and percussion

### Map a physical kit

1. Click **+ Drums** to create a Basic Drum track. Open **Transport > Devices > Manage Instruments…**, click **Add…** and choose **MIDI drum pad**. For a saved pad, select it and click **Drum kit**.
2. Enable **Learn from next hit** and strike the kick pad. Check the incoming MIDI channel and note, choose a **LOTRO drum sound** and click **Set mapping**.
3. Repeat for the snare and hi-hat. Choose **Ignore hit** for a trigger you do not want. A channel-specific mapping takes precedence over **Any channel**. Unmapped hits are ignored.
4. Use **Save kit…** to keep a named preset. Click **OK**, route the pad to your Basic Drum track and arm it. Test one pad at a time before recording the kit.

### Remap notes already in a song

Choose the Basic Drum track and open **Tracks > Percussion mapping**. Assign each source pitch, save a preset if useful and click **OK**. This changes the notes throughout the track, including their MIDI export pitches. Keep a copy if you also need the original GM drum part.

### Fix short hits and close attacks separately

Composer tries to extend very short drum hits during recording. For an existing passage, use **Compose > Extend short drum hits to 60 ms**. If several different drums should strike together, use **Edit > Align nearby attacks…** instead. See [chapter 11](#11-timing-and-dynamics) for a worked example.

[Back to contents](#contents)

## 17: Recording guitar, bass or voice

### Choose how to keep the performance

Use **Live MIDI** when you want playable notes as you perform. Use **Record audio** when you want to keep the original sound, trim a take or compare translations later. You can record a keyboard and a separate audio input in one pass.

### Connect the instrument

1. Stop playback. Open **Transport > Devices > Manage Instruments…** and choose **Add… > Audio translator**. Select **Guitar**, **Bass** or **Vocal**.
2. Choose the **Audio input** and **Interface channel (1-based)** carrying the signal. For ADAT, use the channel’s position in the interface’s capture stream. The **MIDI channel** is the channel used for routing inside Composer.
3. For Live MIDI, adjust **Noise gate (RMS)** if room noise triggers notes or soft notes disappear. Use **Save…** under **Manage profiles** to keep detector settings. Give the input a distinct name when prompted.
4. Select the instrument in the list and click **Recording mode**. Choose a mode, then use **Recording routes…** to route it to an armed melodic track.

### Check the recording

Play a few notes and check the input level. Record a short take in **Read** mode. After **Stop**, look for a MIDI clip or an audio waveform. A moving meter confirms input activity even if you cannot hear live monitoring.

If the whole waveform arrives late, use a positive **Raw audio correction (ms)** in **Recording mode…** for the next take. Set live MIDI latency separately.

### Check the input before a take

The red **R** shows that Lute is armed. Stop playback and play a few notes. The two bars marked **IN** show the same mono signal before the fader and pan controls.

If **IN** stays dark, check the device, interface channel and input filter. If a different track responds, check the routes in [chapter 14](#14-connecting-and-routing-instruments).

When you play back a take, the labels change to **L** and **R**. Now the meter shows the output of the track. Compare takes as described in [chapter 18](#18-editing-audio-takes).

[Back to contents](#contents)

## 18: Editing audio takes

### Compare two performances

Expand the audio lanes with the lower **+** on the track header. Folding them hides the waveforms while playback continues. Right-click a clip and choose **Mute audio** or **Unmute audio** to hear one take at a time. Muting the whole track silences its MIDI too.

### Align and trim a take

Drag the waveform body horizontally to move it without snapping to the MIDI grid. Drag either edge to trim the source. For exact values, right-click and choose **Align / trim**. Moving the start before zero hides the portion before the song begins.

To keep just the middle of a performance, set the playhead at the first cut, select the waveform and press **S**. Repeat at the second cut. Remove the unwanted fragments with **Delete**. All fragments still refer to the same original WAV.

### Replace a passage without losing the old take

1. Set a punch range and choose **Replace** as in [chapter 15](#15-recording-midi-and-punching-in). Record one audio source per destination. When the new take overlaps audible audio, it starts muted.
2. Compare both takes, then trim the new one to the passage you want. Right-click the new clip and choose **Apply audio replacement**.
3. Listen across both cuts. The chosen passage now plays. The old passage remains available as a muted alternative. The surrounding audio, MIDI notes and source WAVs are preserved.

[Back to contents](#contents)

## 19: Translating audio to MIDI

### Choose a source and destination

Right-click a waveform and choose **Translate…** to use its trimmed region and position. For an external PCM WAV, select a melodic track, place the playhead and choose **Transport > Recording > Translate**. Browse to the file and select the channel carrying the instrument.

### Compare the same short passage

Choose an **Analysis profile** such as **Guitar**, **Bass** or **Voice / melody**. Enable **Allow overlapping pitches** for chords. Use a dry recording of one instrument when possible.

**Baseline** gives a starting point for comparison. **Fundamental Recovery + Refined Attacks** helps when the lowest pitch is weak or note starts are hard to locate.

**Basic Pitch (ONNX, original)** uses the original neural method. Try **Basic Pitch (ONNX, latest)** for the newer refinements. Choose **Use bundled** to return to the supplied model. Raise the minimum amplitude cautiously if quiet stray notes appear. A longer minimum note can also remove fast notes you meant to keep.

### Insert and listen

Click **Translate**. Check the detected note count and destination, then click **Insert MIDI clip**. Mute the source waveform and listen for missed attacks, extra notes and octave errors. Undo the insertion before trying another version in the same place. Later changes to the waveform do not move the MIDI clip.

**Need a different track?** The recorded position is fixed in this dialog. To translate the original file elsewhere, select another melodic track, set the playhead and use **Transport > Recording > Translate** to browse for the WAV.

[Back to contents](#contents)

## 20: MIDI control surfaces

### Connect the controls

1. Stop playback and release the faders. Choose **Transport > Devices > MIDI Control Surfaces**. Select the controller’s input and its own feedback output, or choose **None (input only)**. Click **Connect / update**.
2. Open **Transport > Devices > Surface Profiles**. Match the profile to the hardware mode. X-Touch Compact and Extender use Mackie Control profiles. The nanoKONTROL2 has separate DAW and factory CC profiles.
3. Give each eight-strip unit a different bank position. For two adjacent units, use positions 1 and 2 for tracks 1 to 8 and 9 to 16. Test one fader and one pan control on each before enabling feedback.

### Assign a control

Open **Transport > Devices > MIDI Learn… > Learn new**. Select the surface and destination. Move the control and select its position message. For a touch-sensitive fader, ignore the separate touch switch. Click **OK**. See [appendix D](#appendix-d-control-surface-reference) for bank and profile settings.

Use **MIDI Surface Layers…** to choose which units control automation. Leave the others on the mixer. Release the controls before changing banks, profiles or layers. If a motor resists your hand, stop and check the pairing.

### Keep a working setup

Choose **Export Surface Configuration…** in **Devices** to back up profiles and learned controls. If a port changes, use **Manage Saved Surfaces… > Reassign / reconnect**. Select that unit’s new input and its own output. Keep identical controllers in their original bank order.

### X-Touch Compact example

**Position 2** puts this unit on tracks 9 to 16 in the first bank. With **Jog by bars** selected, the right encoder moves the playhead one bar at a time.

**Send hardware feedback** is on. Pair the output with this unit so the correct faders move.

For the encoder options and other profiles, see [appendix D](#appendix-d-control-surface-reference).

[Back to contents](#contents)

## 21: Finding LOTRO problems

### Go straight to the passage

Open the **LOTRO** tab or choose **Compose > LOTRO diagnostics**. Double-click an issue, or select it and click **Go to warning** in the sidebar. Play from just before the problem. Fix one cause at a time and check the list again.

### Range and timing

**Outside the playable range.** The pitch remains in the project and can go to MIDI, but LOTRO playback and ABC export omit it. Change instruments, transpose the phrase or select the notes and choose **Compose > Fit notes to LOTRO range**. Listen for jumps where individual notes moved by an octave.

**Short note.** A note lasts less than 60 ms. Drag its right edge or use the drum command in [chapter 16](#16-drum-pads-and-percussion). **Rapid attack** means two distinct starts in the same part are less than 60 ms apart. Align a chord meant to sound together. For two separate hits, increase their spacing.

### Six pitches in a part, 64 voices in the ensemble

A part can have up to six different pitches sounding at once. Shorten an overlapping note, remove a doubling or give a chord tone to another player.

Enable **Workspace > Show total polyphony graph** and click **Peak**. The graph estimates audible voices, including ringing strings and releases. A chord may still be ringing when the next one starts. Thin repeated attacks at the peak and listen again. Moving a note to another part alone will not reduce the total.

[Back to contents](#contents)

## 22: Previewing and exporting LOTRO ABC

### Prepare the parts

Save the project, check **Song Info** and clear any temporary solos. Review range and timing warnings. A recorded waveform needs MIDI notes before it can contribute to ABC. [Chapter 19](#19-translating-audio-to-midi) explains how to translate it.

### Keep the timing you need

Start with **Project > ABC timing mode > Direct authored timing**. If a dense passage sounds uneven after conversion, compare **Organic Single-Stage** and **Organic Multi-Stage 2** in ABC Player. For a project using more than one MIDI port, choose Direct.

**Project > Convert meter map for ABC export** uses the opening meter if its lower number is 4. Otherwise it uses 4/4. It redraws bar lines in the export copy without moving notes in time. Check the accents around each former meter change.

**Project > Convert tempo map for ABC export** expresses tempo changes at the opening BPM. Elapsed time is preserved to the nearest tick before ABC timing adjustments. Notes can fall in different bars. For a song with both kinds of change, enable both conversions.

### Check the result

Choose **Project > Preview in ABC Player**. Read any warnings about omitted notes, dynamics or timing. Listen to the busiest bar and any tempo changes. Use **Project > Configure ABC Player…** if you need to select an external player.

Choose **Project > Export LOTRO ABC**. Save a new .abc file, reopen that file in ABC Player and test it in LOTRO before rehearsal.

[Back to contents](#contents)

## 23: MIDI, WAV and playback timing

### Choose what the other musician needs

| Send this | When the other musician wants to |
| --- | --- |
| Composer project | Edit the arrangement, clips, routing and automation. |
| MIDI file | Work on the notes in another music program. |
| LOTRO ABC file | Play the arranged parts in the game. |
| Stereo WAV file | Hear a recording of the synthesized arrangement. |

### Exchange notes with another editor

Choose **Project > Export MIDI…** and save a new .mid file. Check **GM** programs first. Supported notes, tempo and meter events, controllers and port assignments travel with the file. A player that ignores MIDI port information may combine parts that use the same channel on different ports.

For a quick check, import the MIDI as a new project and compare the beginning, a tempo change and the ending. Keep the .cmpsr for further arrangement work.

### Render the synthesized mix

Choose the sound source you want, then **Project > Render WAV**. Leave a few seconds for the last chord to decay. Composer renders 44.1 kHz, 16-bit stereo audio with the current synth, mix and automation. Listen to the end of the saved file before sharing it.

**Recorded waveforms play separately.** The WAV render contains the synthesized parts. It omits the original audio takes you hear in the timeline. To keep those recordings with the song, collect the project audio as described in [chapter 24](#24-saving-moving-and-recovering-projects).

### Correct delayed LOTRO samples

If an instrument sounds late even though its notes line up, try **Edit > Options… > Sample timing > Correct LOTRO sample onsets**. Compare the same passage with the option off and on. It advances known slow attacks for LOTRO playback, WAV and ABC where the timing allows. The written starts and note ends stay unchanged.

Leave **Also apply to MIDI export** off for ordinary MIDI exchange. Enable it only when the destination uses the corresponding LOTRO sounds.

[Back to contents](#contents)

## 24: Saving, moving and recovering projects

### Protect the working copy

Use **Ctrl+S** for the current project and **Project > Save as…** for a separate version. A star in the title means you have unsaved changes. Wait for saving to finish before closing Composer. If a file changed outside Composer, save your work under a new name before comparing the two copies.

Under **Edit > Options… > Saving & recovery**, the defaults are a recovery snapshot every 60 seconds and five previous project versions. Autosave pauses during recording. A snapshot helps after a crash. A backup lets you return to an earlier saved arrangement.

### Move a project containing recordings

1. Save the song. An audio clip points to a WAV on disk. Copying the .cmpsr alone can leave the waveforms unavailable on another computer.
2. Choose **Transport > Recording > Collect Project Audio…** and select a parent folder. Composer creates a separate project copy with its referenced audio. Your open project stays where it was.
3. Move the entire new folder, including **ComposerAudio**. Open the copied .cmpsr and play a take before removing any old copies.

If a source has already moved, open **Transport > Recording > Manage Audio Sources**. Select the missing recording, choose **Relink selected…** and locate the original WAV. Check the affected clips, then save.

### Recover the right version

**After a crash**, choose **Project > Recover autosave…** and inspect the available snapshots. **After an unwanted save**, choose **Project > Restore project backup…** and select an older version. Both open an unsaved copy. Use **Save as…** with a new name before comparing it with the existing file.

**After an interrupted recording**, select a melodic track and open **Transport > Recording > Recording Library**. Use **Recover copy…** for a recoverable take. Check its position at the cursor. **Archive / restore** hides or restores a take in the selectors while leaving its file on disk.

[Back to contents](#contents)

## 25: Troubleshooting

### The song is silent

Open the example composition and try **Transport > SoundFonts > Use GM Synth**. If it plays, check the installed LOTRO bank. If only one track is silent, check the track and bus mutes, other solo buttons, level and volume automation. For an audio take, check the clip’s mute state and source file.

### I hear the same part twice

Mute the waveform after translating it. If the doubling remains, look for a second MIDI clip on the same track. For live input, check whether more than one armed track listens to the same device through **Any / Omni**.

### Record gives me a curve or an empty take

Return to **Transport > Automation Mode > Read** and arm the intended track with **R**. Check the source and channel in **MIDI Recording Routes**. Clear an old punch range. If a pad is silent, confirm its mapping and Basic Drum destination. For a missing device, try **Transport > Devices > Restore Saved Devices**.

### The exported song sounds different

Check the selected **GM** and **LOTRO** instruments, the mute and solo states and the ABC warnings. ABC approximates volume changes at note starts and keeps the initial pan. A fade during a long held note may sound different. Use the WAV render to share the synthesized performance.

### A pane is gone or playback stops when I edit

Choose **Workspace > Restore all panes** and check **Show Stats / Song Info sidebar**. To keep hearing a passage while changing notes, open **Edit > Options… > Editing & meters** and enable **Keep playback running during note edits and REL fader changes**. A sustained note may sound again when playback refreshes.

### A long session is using a lot of memory

Try **Transport > Audio Meters > Velocity**. Stop playback, wait for recording or export to finish, then choose **Transport > Release Idle Resources**. The sounds reload on demand. If memory keeps climbing, use **Help > Memory diagnostics…** to compare readings before and after the same passage.

[Back to contents](#contents)

## Appendix A. Default shortcuts

| Area | Action | Default |
| --- | --- | --- |
| Project | Save | Ctrl+S |
| Project | Undo / redo | Ctrl+Z / Ctrl+Y |
| Transport | Play or pause | Space |
| Transport | Add marker | M |
| Transport | Current or previous bar / next bar | Ctrl+Home / Ctrl+End |
| Transport | Back or forward five bars | Ctrl+Left / Right |
| Transport | Back or forward ten bars | Ctrl+Shift+Left / Right |
| View | Zoom / scroll horizontally | Ctrl+wheel / Shift+wheel |
| Ruler | Select a time range | Shift+drag |
| Clips | Toggle one / select a range | Ctrl+click / Shift+click |
| Clips | Copy by dragging / slip contents | Ctrl+drag / Alt+drag |
| Clips | Resize nearer edge | Shift+drag |
| Clips | Copy / paste clips | Ctrl+Shift+C / Ctrl+Shift+V |
| Clips | Split at playhead | S |
| Piano Roll | Place one note with Draw off | F4+click |
| Piano Roll | Select all in the editing area | Ctrl+A |
| Piano Roll | Add or remove one note | Ctrl+click |
| Piano Roll | Cycle overlapping notes | Shift+click |
| Piano Roll | Draw a selection box / add to it | Shift+drag / Ctrl+Shift+drag |
| Piano Roll | Copy / paste notes | Ctrl+C / Ctrl+V |
| Piano Roll | Remove one note | Right-click |
| Selection | Delete selected notes or clip | Delete |

### Change a shortcut

Choose **Edit > Options… > Shortcuts** and click the current binding. Hold the keys and perform the click, drag or wheel gesture in the capture area. For a keyboard command, release the keys to accept. Review any conflicts.

**Esc** cancels capture. **Space** alone clears a binding in this window. To assign it as a command, type **SPACE** in the text field and click **Apply typed**.

[Back to contents](#contents)

## Appendix B. LOTRO instrument ranges

The Piano Roll uses sounding pitches. Middle C is **C4** (MIDI 60). Turn on **Workspace > Show LOTRO playable range** to see which pitches the active part can use. The endpoints below are inclusive.

| LOTRO instrument | Roll range | MIDI |
| --- | --- | --- |
| Basic Theorbo | C1 to C4 | 24 to 60 |
| Basic Harp, Misty Mountain Harp | C2 to C5 | 36 to 72 |
| Basic Lute, Lute of Ages | C2 to C5 | 36 to 72 |
| Basic, Brusque and Lonely Mountain Bassoons | C2 to C5 | 36 to 72 |
| Basic Horn | C2 to C5 | 36 to 72 |
| Basic Cowbell, Moor Cowbell, Basic Drum | C2 to C5 | 36 to 72 |
| Basic Bagpipe, Basic Clarinet | C3 to C6 | 48 to 84 |
| Bardic, Basic, Lonely Mountain and Sprightly Fiddles | C3 to C6 | 48 to 84 |
| Traveller’s Trusty Fiddle | C3 to C6 | 48 to 84 |
| Student’s Fiddle, effects | C3 to D3 | 48 to 50 |
| Student’s Fiddle, pitched notes | G3 to C6 | 55 to 84 |
| Basic Flute, Basic Pibgorn | C4 to C7 | 60 to 96 |
| Jaunty Hand-knells | C5 to C8 | 72 to 108 |

### Check exceptions by ear

**Student’s Fiddle** has a gap between its effects and pitched notes. For **Basic Drum**, a key selects a hit. Check the drum names beside the roll or in the mapping window. The assigned sounds matter more than octave numbers.

### Preserve the shape of the melody

If a whole line is too low, try **Clips > Transpose clip…** and raise it by 12 semitones. If only one or two notes fall outside the range, select just those notes and try **Compose > Fit notes to LOTRO range**. Compare the interval before and after each changed note.

[Back to contents](#contents)

## Appendix C. Files and musical terms

| File or folder | What to keep it for |
| --- | --- |
| .cmpsr | The editable song, including references to audio takes. |
| .cmpsr.backups | Earlier saved versions beside the project. |
| ComposerAudio | Recordings in a collected project folder. |
| .mid or .midi | Notes and performance data for MIDI programs. |
| .abc | Parts for LOTRO and ABC Player. |
| .wav | A recorded audio source or a rendered stereo mix. |
| .sf2 | A SoundFont containing instrument sounds. |
| .mphrase | A phrase exchanged between libraries. |
| .cmpsurface | Saved control surface profiles and learned mappings. |
| .mstudio | An earlier Composer project. Open and save a copy. |
| .msx | A Maestro project. Keep the original source MIDI with it. |

### Reading the editor

**Track** One instrument’s lane in the arrangement and its matching mixer strip. A track can contain many clips. A **clip** is a section you can move, copy or split. A **take** is one recorded performance.

**Playhead** The vertical line showing where playback or a time-based edit begins. A **marker** gives a name to a position you want to revisit.

**Attack** The moment a note starts. **Velocity** describes how strongly it starts. **Duration** is the length of the written note. A sounding string may continue past its end.

**Automation** A series of changes over time, such as a fade or pan movement. **CC** means MIDI continuous controller. CC7 controls volume and CC10 controls pan.

**Polyphony** The number of pitches or voices sounding together. A single part’s written pitches and the ensemble’s audible voices are counted separately.

[Back to contents](#contents)

## Appendix D. Control surface reference

Start under **Transport > Devices > Surface Profiles**. Choose the mode that the hardware is actually sending. Open **MIDI Monitor** in the same menu to see which messages arrive as you move a single control.

| Controller or mode | Default assignments |
| --- | --- |
| X-Touch strips | Eight faders control tracks. Turn a knob to pan. |
| X-Touch in Mackie Control | Push the pan knob to center. Select chooses a track. |
| Compact right encoder | Notes 46 and 47 move back and forward by bank. |
| Compact navigation | Notes 48 and 49 move one track at a time. |
| Extender display | Track names, colors and MIDI activity with feedback. |
| nanoKONTROL2 DAW | Pitch-bend faders, relative pan and transport buttons. |
| nanoKONTROL2 factory CC | CC0 to 7 for faders, CC16 to 23 for pan. |
| Factory CC strip buttons | CC32 to 39 solo, CC48 to 55 mute, CC64 to 71 arm. |
| Factory CC transport | CC41 play, CC42 stop, CC45 record, CC43 home. |
| Factory CC bank buttons | CC58 previous bank, CC59 next bank. |

### Change what the controls follow

For the Compact, choose **Jog by bars** or **Jog by beats** in the profile to change the right encoder’s action. The bank controls move the configured group of strips together. A saved unit that is disconnected still reserves its position.

In **MIDI Learn**, track slot 0 follows the selected track. A fixed slot keeps its track number. A strip set to follow the device bank moves when you change banks.

### If a fader jumps or appears to do nothing

A nonmotorized fader may need to reach the current value before it takes control. Move it slowly across the on-screen position. For a motorized fader, check that the feedback output belongs to the same physical unit.

If the monitor shows a pitch-bend value wrapping from 16383 to 0 halfway through a smooth sweep, choose the signed ALSA option for that input. Keep the normal encoding when the value rises steadily from 0 to 16383.

[Back to contents](#contents)

## Appendix E. Running a development build

### Start from an extracted archive

A developer archive needs a desktop Java runtime, version 21 or later. Extract all the files together. A native installation already has its own runtime.

**Windows** Open the extracted folder and double-click **Start Composer.bat**.

**Linux or macOS** Open a terminal in the extracted directory and run `bash start-composer.sh`.

If the archive contains **Composer.jar**, you can also open a terminal in its directory and run `java -jar Composer.jar`.

### Build from a source checkout

Use a full JDK 21 and Maven. Open a terminal in the project folder that contains **pom.xml**. Run the following commands one at a time.

1. Run `mvn -version` and confirm Maven is using JDK 21.
2. Run `mvn clean test package`. Wait for the tests and packaging to finish successfully.
3. Run `java -jar target/Composer.jar`. Open **Help > About Composer** and check the version before opening a copy of an important project.

### Check the build on your system

Open the example composition and test playback. Save a copy, close and reopen it, then preview the ABC. If you use hardware, test a short recording and check the assigned inputs before a longer session.

### Report a problem

Include the version from **About Composer**, your operating system, the sound source and any device models. Give the shortest sequence of steps that reproduces the problem. Describe what you expected, what happened and the exact wording of any message.

For timing problems, identify the track, bar, tempo and meter. For a recording issue, include the recording mode, input route and latency setting. A small test project or cropped screenshot is usually enough. Remove private paths and unrelated material before sharing.

[Back to contents](#contents)
