# Evolve

A fitness tracker for Android: a Rust engine with a native
[Jetpack Compose](https://developer.android.com/compose) interface, styled
after [Chippy](https://github.com/singularity098/Chippy) (its dark looks,
Jost type and painted highlights, plus *Lotus*, the icon's blues).
Everything stays on the phone, and can be exported and imported whole.

<p>
  <img src="docs/screenshots/home.jpg" width="300" alt="Home: this week's count, the streak and body weight, and the activities to choose from">
  &nbsp;
  <img src="docs/screenshots/weights.jpg" width="300" alt="A weights activity under way: the weigh-in reminder, set buttons and the rest timer">
</p>

## Downloads

No GitHub account needed:

- [Latest release](https://github.com/singularity098/evolve/releases/latest)
- [Development build](https://github.com/singularity098/evolve/releases/tag/dev): the newest code, less tested

Each has two APKs: the one for the phone, and a small one for a Wear OS watch (`-wear.apk`,
[optional](#evolve-on-a-watch)).

Once a day Evolve looks whether there's a newer build and shows a notice that opens its release
page; turn that off or pick development builds in Settings → Updates. It never downloads or installs
anything, and sends nothing about you.

## Using it

Six tabs along the bottom, and a swipe sideways moves between them (except
on a GPS activity's map, which takes the drag for itself):

* **Home**: a greeting and the date, and under them on one line this week's count, your streak
  (days in a row with an activity) and your latest body weight. Choose
  today's activity, gathered in groups that open with a tap on their
  heading (all folded away when the app starts): *Body* (weights, nerve
  gliding), *Mind* (meditation, breathing), *On foot* (walk, run, hike),
  *Bike* (bike ride, stationary bike) and *Vehicle* (car, plane and boat
  rides). The order button
  beside the heading sorts them: the standard order, most used, most
  recent, A to Z, or arranged by hand (the groups, and the activities in
  each); a group comes where its first activity would. The three-dot
  menu at the top right logs your body weight (any day, active or not) or
  a past activity, entered by hand or drawn on a map. Today's activities are listed at the bottom.
  Last night's sleep and today's steps have cards side by side near the top, once your
  watch is connected (see [Sleep](#sleep) and
  [Heart rate and steps](#heart-rate-and-steps)).
* **Active**: the activity under way (greyed out when there isn't one).
* **History**: every activity, newest first, filtered by kind or searched by
  name and notes. Tap one for everything about it: the map of a hike (pan
  and zoom it), steps a minute, every set of a lift, each breath hold, and your heart rate if a watch recorded it. Rename, add notes, delete, or save a
  GPS track as GPX. **Fewer points…** thins a track to take less room: a
  slider sets how closely it must keep to the way it went (from 1 m to
  1 km), the map shows the result and the points and size it would keep,
  and the distance and times stay as recorded (and a stop keeps how long
  it lasted). Where a GPS activity stood still for 10 minutes or more
  (within ~50 m: out of the car for a walk, off the boat for a snorkel)
  the map marks it with an amber pause sign, and the stops are listed with
  their times and how long each was (waiting to set off, or the recording
  left running after arriving, doesn't count). The map of an activity
  under way marks them too, as soon as one has lasted 10 minutes, while
  you're still there. **Late start…** is offered
  when a recorded GPS activity ended more than 100 m from where its
  recording began: the recording probably started late. The missed start
  is filled in from where it ended (taken as where it began) straight to
  where the recording began, dashed on the map; a slider sets how long it
  took (at first, what the trip's average speed suggests), and the
  distance, moving time, time and start time grow to match. It can be
  changed or taken off again (**Undo**), on any past activity.
* **Graphs**: a card a measure, in groups (*Body*, *Strength*, *On foot*,
  *Bike*, *Mind*, *Everything*), over a month, three, six, a year or all time.
  Each has its latest value, a small graph and how it's changed; the ones in
  bars add up seven days at a time, the last seven bright, against your average
  seven. A group shows once you've done something in it. Tap a card for its
  graph in full, with the rest of its group beside it: body weight; sleep (the
  score, time asleep, each stage, times woken, efficiency, bedtime and wake
  time, heart rate, blood oxygen and breathing rate); daily steps; for any exercise its
  estimated one-rep max, heaviest set, volume and reps; lifting volume;
  distance, pace, speed, climb, steps and duration (by kind); longest and
  average breath hold; meditation; activities and minutes per week; the
  average and highest heart rate of activities (by kind). Tap or hold
  the chart to read a point.
* **Calendar**: a month, a year or all years. The month marks the days you did
  something by what it was; tap a day to list its activities below. The year is
  twelve small months, and all years a tile a year with a bar a month: tap one
  for its numbers (activities, active days, time, best streak, how far you
  walked, ran or rode, what you lifted, the longest and farthest outings).
* **Settings**: design routines and interval programs, the exercise
  library, the weigh-in log; reminders (a notification at a time you set, on
  the days you pick, for any activity: tap it and that activity starts); keeping the screen on, sounds (and whether
  other apps' music is left alone, turned down or paused while one plays),
  vibration and the default rest; the breathing counts; the sleep goal and your highest heart rate; units; the map
  (light, dark or automatic, and the offline radius); the backup folder;
  the look (one of twelve themes, Lotus by default, and a contrast level:
  Standard, High or Maximum, for brighter text and plainer edges, whatever
  the theme). Weeks start on Sunday.

### Activities

* **Weights.** Routines are designed in detail in Settings: any number of
  barbell, dumbbell, kettlebell, machine, cable or bodyweight exercises,
  each with its own sets (reps and weight per set) and rest. During the
  activity a bar across the top fills as sets are done, and each set is a
  round button showing its reps (a thin light grey ring until it's done,
  the next one a little brighter with a soft wash inside, then a disc
  filled with the theme's paint): tap it when done and the rest timer
  starts, with a sound and a buzz when it's over (also with the screen
  off). The rest panel floats over the bottom of the list: a dial that
  empties, which set comes next, and Skip, −15 s and +30 s; when the
  rest runs out it stays up, in a soft amber, counting how far over
  you've gone until the next set (or Done). Hold a set to record fewer
  reps or change its weight; the ± buttons change the weight for the
  sets still to do. Add exercises or sets as you go. An exercise with
  every set done is marked off and folds down to a thin row with a tick
  (tap it to open it again) until another set is added; the list stays
  where it is rather than scrolling to the next. The activity
  notification shows the current exercise's sets as circles, to tap off
  from the lock screen or another app. Until today's body weight is
  logged, a reminder at the top offers to log it; once it is, it's
  marked off like a finished exercise. When saving, the routine can take
  on today's weights.
* **Walk, run, hike, bike ride.** GPS tracking on a map, the trail drawn
  behind you so the way back is easy to find, with distance, pace or
  speed, and climb. The pace or speed is how fast you're going now (the GPS's
  own reading, so it keeps up with a plane taking off or landing), not the
  average, which the history shows. Where you are is an arrow, turned the
  way you're going. A long trail (a four-hour flight) is thinned to what
  can be seen as it's drawn, so the map keeps up. Pause and resume (the trail breaks while paused). Going
  far too fast for the activity for a while (driving home from the trail
  without ending the hike: over ~12 mph for a walk or hike, ~20 mph for a
  run, ~45 mph for a ride, for 20–30 s) pauses it by itself, back at the
  moment the speed went up, so the drive isn't counted. Coming back to
  where you started (within ~60 m, having gone at least 200 m away) and
  standing still there for three minutes pauses it too, as of when you
  stopped, with a notification that rings (and a Resume button): the
  activity's most likely over and you forgot to finish it. When it's saved the name defaults to where you started ("Central Park").
  Walks, runs and hikes also count steps with the phone's pedometer (if it has
  one, and with the physical activity permission): shown live, in the
  notification and the history (with steps a minute), and graphed.
* **Car ride, plane ride, boat ride.** Mapped and measured like the others
  (speed, not pace; they never pause themselves for going fast, though
  coming back to the start and standing still does), but they're trips, not
  exercise: they stay out of the week's count, the streak and the graphs.
  They're in the history and the calendar. A plane's fixes are kept up to
  the speed of sound (GPS works in flight mode, with a window seat), and a
  plane ride shows its altitude as it flies, and after, the highest it went
  and a graph of its altitude over the flight. Their
  tracks are thinned as they're saved, to within 5 m of the way they went:
  a long drive or a flight is mostly straight lines, so that keeps a small
  part of the points, and the map looks the same. Car and plane rides
  don't download the offline map as they go (a fresh 20-mile square every
  few minutes, or seconds in the air, would be hundreds of megabytes over a
  long trip); the map still loads what you look at.
* **A past trip, drawn on a map** (Home → ⋮ → *Draw a trip on a map*): a drive,
  safari, flight or walk that wasn't recorded. Tap the map, or find an
  address or a place by name, for each place it went through, in order.
  With *Follow the roads* on (car, bike, on foot) the way between them
  follows roads or paths ([FOSSGIS's OSRM](https://routing.openstreetmap.de),
  the directions openstreetmap.org uses); switched off, the next leg is
  straight, for off-road tracks; planes and boats always go straight (a
  flight along the great circle). Then the day, the time it started and how
  long it took (guessed from the route), and a name (from where it started
  and ended). It's saved with its map like a recorded one.
* **Stationary bike.** A free-ride stopwatch, a countdown, or an interval
  program: blocks of timed intervals, each block repeated as many times as
  you like. For example: get ready 10 s, warm-up 5 min, then 5 × (all out
  20 s, recover 2 min), then cool-down 5 min. Each interval change sounds
  (high for hard work, low for rest) with an evenly timed tick for each of the last three seconds.
  The ring is the whole program: each interval round it to scale in its
  intensity's colour (from the theme's own calm one, blue in Lotus, to red), thicker the harder it is, the current one swollen and
  filling smoothly at the screen's frame rate. The next three intervals are
  listed below. What the ride burns and how far it would have gone on a flat road
  are estimated as you go, and in the history set beside the same time ridden
  easily or moderately: from how hard each interval is (METs, after the
  Compendium of Physical Activities) and your latest weigh-in. For a ride without intervals, say
  how hard it was. They're rough, and stay out of the totals and graphs.
* **Meditation.** A quiet countdown, a fine ring round a lotus that slowly
  opens and closes, with a singing bowl at the end; or enter a session done
  elsewhere afterwards.
* **Breathing.** Four kinds to choose from. *Equal breathing* (4 seconds in, 4
  out, 7 cycles), *box breathing* (in, hold, out, hold, 4 seconds each, 4
  cycles) and *4-7-8 breathing* (in 4, hold 7, out 8, 4 cycles) are paced for
  you: the globe fills and empties, each step is counted down with a soft note
  (high for in, low for out), and a bowl sounds at the end. The cycles, and the
  seconds of the first two, are settings.
  *Breath holds* go on for as many rounds as you like: breathe deeply 40
  times (an optional pacing guide, a globe of level lines that fills with
  light and empties with each breath), tap, breathe out fully and hold while a
  stopwatch runs;
  tap when you must breathe, take a full recovery breath and hold it for 10
  seconds; then the next round begins. The counts are settings (the pace in
  hundredths of a second, 2.38 s a breath by default, with a slider on the
  screen for up to 25% faster or slower), and the Graphs tab tracks your
  longest hold.
* **Nerve gliding.** Gentle nerve flossing: the median, ulnar, radial and
  sciatic glides, each a *slider* (the nerve is drawn one way at one end as
  it's given slack at the other, so it slides without being stretched). The
  ulnar one's arm movement, speed and limits are from an NHS leaflet. Each
  glide has a moving figure showing it (a body of glass with the nerve lit
  inside, sliding as it does), and beside it the hand or foot from close by: how
  it's held and turns, where the nerve's branches run, and, lit, the fingers and
  the side it serves; then where to start and what to do, and set
  buttons for the left and right sides: two sets of eight slow reps a side
  to begin with. The glides, sets and reps are settings.

The screen can be kept on during activities (a setting, and the sun button
in each activity changes it just for that one). An activity carries on in the
background with a notification, and survives the app being closed.

### Sleep

Evolve reads the sleep a watch records from
[Health Connect](https://developer.android.com/health-and-fitness/health-connect),
where the watch's own app puts it: OHealth for a OnePlus Watch, or any other
app that writes sleep there. Allow OHealth to write sleep in Health Connect,
then tap the sleep card on Home and **Connect**. New nights are read whenever
Evolve is opened (once the watch has synced with its app). Evolve only reads:
it never writes to Health Connect, and the nights stay on the phone and in
your exports.

The card opens your last 14 nights side by side: a bar each, split into deep,
light and REM, against your goal. Tap a bar to see that night (last night, to
begin with): its stages through the night, from awake at the top to deep at the
bottom, how long each lasted, and how it compares with the average. **Weeks**,
**Months** and **Years** above the bars make each bar the average night of a
week (from Sunday), a month or a year; tap one for its averages, and change tab
to zoom in or out around it. Then come
the averages for this week (from Sunday), this month and this year; times
woken, efficiency, and the heart rate, blood oxygen and breathing rate if the
watch shares them; and what made the score. Every night (and nap) is listed
below; tap an older one and the bars go back to the two weeks before it. Without the older-data permission Health Connect
gives the 30 days before it was connected.

The stages come from the watch's app too. If a night says none were shared,
OHealth put only its times in Health Connect: look at the same night there
(Data and access, Sleep) to see what it holds.

Sleep in two parts is one night: up for an hour or less, or, once you've
slept two hours, up for as long as five hours and asleep again before noon.
The time up counts as awake (though not as in bed). One long time awake is
pointed out under unbroken sleep in the score, and an hour of it leaves that
part no points.

The **sleep score** is Evolve's own, out of 100. OnePlus doesn't publish how
OHealth's is worked out, so this one weighs the same kinds of things: time
asleep against your goal (35, the goal is a setting), deep sleep (20), REM
(15), unbroken sleep (15), a regular bedtime (10) and the heart rate against
your usual (5). Whatever the watch doesn't give is left out and the rest
make up the 100. It's a guide, not medical advice.

### Heart rate and steps

The same connection gives every activity but car, plane and boat rides its
heart rate, past ones too: a chart, the average, highest and lowest, and the
average in the history's list. Weights show the peak around the end of each
set; meditation, breathing and nerve gliding how far your heart settled from
the first third to the last; the rest the time in each zone, once your highest
heart rate is set in Settings (the zones are tenths of it, from half up).

Under the chart are marks for what you were doing: a dot for each set done, a
bar for each interval (in its intensity's colour) or breath hold, with the hard
intervals and the holds shaded up through the chart. Tap the chart
to see which. (Breath holds from before the marks were kept are placed about
where they were, from how long everything took. Bike rides from before the marks were kept have them if the
program still has as many intervals and the ride wasn't paused.)

Health Connect's isn't live. The watch passes its readings to its own app, that app to
Health Connect, and Evolve reads them when it's opened, for three days after
an activity (or with **Check** on the activity). How many there are is up to
the watch: every activity says. Without the older-data permission, only
activities from the last 30 days are looked up. For a reading about every
second, as it happens, there's Evolve's own app for the watch:

### Evolve on a watch

A small app (under half a megabyte) for a Wear OS 3 or later watch. It has nothing to start: when
an activity begins on the phone, the phone wakes it, and it measures the heart
rate until the activity ends, screen off and all, sending it over every two
seconds. It's shown under the time and in the notification, and kept with the
activity. When there's none, the same line says why: no watch connected, no Evolve on the watch, or no
readings (it may be off your wrist). Out of the phone's reach the watch keeps what it measures (for up to
three hours) and passes it on when it's back. Measuring all the time takes more
of the watch's battery, only during activities; car, plane and boat rides don't
ask for it. *Settings → Sleep and heart rate* says whether the phone has found it.

It's written for the OnePlus Watch 2 but hasn't been tried on one yet. The two
talk through Google Play services, and only if both APKs come from the same
place (they must have the same signature).

To put it on the watch, with `adb` on a computer on the same Wi-Fi:

1. On the watch, *Settings → About* (or *About watch*): tap the build number
   seven times. Then in *Developer options* turn on *ADB debugging* and
   *Wireless debugging*, and choose *Pair new device*.
2. Pair (the address and code are on that screen), then connect (the address
   on the screen before it, whose port is different):

   ```bash
   adb pair WATCH_IP:PAIRING_PORT
   ```

   ```bash
   adb connect WATCH_IP:PORT
   ```
3. Install it (`-s WATCH_IP:PORT` keeps it off a phone that's plugged in too):

   ```bash
   adb -s WATCH_IP:PORT install -r Evolve-VERSION-wear.apk
   ```
4. Let it use the heart rate, also in the background, and keep the battery
   saver off it:

   ```bash
   adb -s WATCH_IP:PORT shell pm grant io.github.singularity098.evolve android.permission.BODY_SENSORS
   ```

   ```bash
   adb -s WATCH_IP:PORT shell pm grant io.github.singularity098.evolve android.permission.BODY_SENSORS_BACKGROUND
   ```

   ```bash
   adb -s WATCH_IP:PORT shell dumpsys deviceidle whitelist +io.github.singularity098.evolve
   ```
5. Open it once: Android doesn't wake an app that never has been.

   ```bash
   adb -s WATCH_IP:PORT shell am start -n io.github.singularity098.evolve/.wear.MainActivity
   ```

It says *Ready*. Turn wireless debugging off again: it uses battery.

Daily steps are Health Connect's count for each whole day, from the watch and
whatever else writes them there, each step counted once. (An activity's own
steps still come from the phone's pedometer.) Tap the card on Home for the
graph, which leaves out today until it's over.

### Maps

Maps are [MapLibre](https://maplibre.org) with
[OpenFreeMap](https://openfreemap.org)'s vector tiles: free, no API key, no
usage limits, and offline use allowed (OpenStreetMap's own tile servers
forbid bulk downloads, so they can't be used for this). At a GPS activity's
first fix, the map within 10 miles in every direction (a setting) is
downloaded for offline use, at every zoom, and again whenever you've gone
halfway to the edge; it's a few megabytes. Areas older than two weeks are
deleted. Place names come from OpenStreetMap's Nominatim, then Android's
geocoder.

The map is dark indoors and at night and light outside in daylight, by
the light sensor (or always light, or always dark: a setting); the sun and
moon button on a map switches it for that activity. The light map is
OpenFreeMap's Bright; the dark one, Midnight, is OpenFreeMap's Positron
repainted by the app in deep navy with bolder roads and labels. Both use
the same tiles and the same offline cache.

Other good free map sources, should OpenFreeMap ever not suit:
[MapTiler](https://www.maptiler.com) and [Stadia Maps](https://stadiamaps.com)
(free tiers, with a key), [Thunderforest](https://www.thunderforest.com)
(OpenCycleMap and Outdoors styles, free tier with a key) and
[OpenTopoMap](https://opentopomap.org) (lovely for hiking, but no bulk
downloading).

### Your data

*Settings → Your data*: choose a folder, then **Export now** writes
everything (settings, the exercise library, routines, programs, every
activity with its GPS track, every weigh-in and every night's sleep) to one gzipped JSON file
there (`.json.gz`). **Export after every activity** does it automatically
as soon as an activity is saved, keeping the last ten (a setting). **Import**
merges an export (adding what isn't here yet) or replaces everything with
it; older plain `.json` exports still import.

## Building

The engine (`crates/evolve`) keeps the data, runs the activities' logic
(sets and rests, GPS distance with jitter filtering, interval timing,
breath rounds), computes the graphs and does import and export. UniFFI
generates its Kotlin bindings; the Compose app is in `android/app`, the
watch's in `android/wear`, and what the two say to each other in `android/shared`.

```bash
cargo test
```

```bash
ANDROID_HOME=~/Android/Sdk ANDROID_NDK_HOME=~/Android/Sdk/ndk/27.2.12479018 android/build-apk.sh release
```

It needs the SDK's platform and build-tools 35, the NDK, the Rust target
`aarch64-linux-android`, `cargo install cargo-ndk`, Java 17 and Gradle 8.
The APKs land in `android/app/build/outputs/apk/<type>/` and
`android/wear/build/outputs/apk/<type>/`. Every push
to GitHub runs the engine's tests and builds the APKs
(`Evolve-<version>-android-arm64.apk` and `Evolve-<version>-wear.apk`): download them from the run's
*Artifacts* on the Actions tab. A `v*` tag also attaches them to a GitHub
release. CI signs every build with the release key kept in the repository's
secrets, so each one installs over the last. (Builds made before 23 December
2026 used another key: export your data, uninstall, and install anew once.)
A build by hand is signed with the debug key.

## Licence

[MIT](LICENSE). Jost is under the SIL Open Font Licence
(`assets/OFL-Jost.txt`).

<p align="center">
  <sub>Evolve is free software by</sub><br><br>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/lunar-magma/lunar-magma-dark.svg">
    <img src="docs/lunar-magma/lunar-magma-light.svg" alt="Lunar Magma" width="200">
  </picture>
</p>
