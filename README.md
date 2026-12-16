# OfflineMap — Android 0.1.1

OfflineMap is a minimal, native Android map and personal GPS-tracking app. It uses a white/blue theme by default, dark mode, and an adjustable accent color. It does not require a login, backend server, paid Google Maps API key, or Google Play Services. Android 8.0 (API 26) or newer is required.

## Install and try it

1. Install the debug APK on your Android phone. Android may ask you to allow installing unknown apps from the app you used to open the APK.
2. Open OfflineMap. Choose **Get started** (online services are enabled) or **Offline only**; grant location access. Precise location is recommended. Turn on device Location and move outdoors for the first GPS fix.
3. Search for a building, barangay, municipality, city, province, region or country. Results depend on the map data available. Include additional address context for ambiguous names. You can also type latitude,longitude or long-press an area of the map.
4. Choose a search result, then select **Drive**, **Walk**, or **Bike** to calculate a route. Each travel mode requests its own routes and time/distance estimates. Swipe horizontally to view any available alternatives and tap one to select it.
5. Tap **Start tracking** to keep the map centered on your moving location. The GPS marker is animated between fixes; its heading arrow, when available, follows movement. Drag, pinch or double-tap to explore. Tap **GPS** to resume following, **Overview** to view the full route, or **Refresh** to recalculate from the current fix.
6. In **Settings**, change the accent color using a swatch or any RGB hex color (for example, #2266E5), switch dark mode, and configure offline maps and online providers. Preferences persist across restarts.

Keep the app visible for live tracking. The display is kept awake while tracking is active. This version does not collect background location when the app is closed. It shows approximate remaining route distance and an off-route notice, but is not a voice-guided navigation or emergency navigation system. Never interact with the phone while driving.

## Upgrade notes for 0.1.1
- Fixed imports on Android devices without the SQLite R-tree module. Existing 0.1.0 map files can be imported again: the app rebuilds a compatible copy on the device without changing the downloaded original. This requires extra free storage and may take a minute or longer. A preconverted pack avoids that extra work.
- Desktop conversion: `python tools/convert_offline_map.py old.offlinemap compatible.offlinemap` (requires Python SQLite with R-tree for the old input).
- New packs no longer require R-tree. The importer validates the compatible database before replacing an installed pack. The map opens to the current location inside the region, or the region overview; successful imports enable offline-only mode automatically.
- The public OpenStreetMap tile endpoint has been disabled, including old saved defaults. The map is offline-first; a user-authorized HTTPS tile provider with appropriate attribution is optional. No mirrors are used to bypass an access block.
- The GPS button opens device location settings if Location is disabled; its label no longer wraps.

## What actually works offline?

| Capability | With internet | No internet, no local pack | No internet, local pack installed |
|---|---|---|---|
| Device GPS location and movement | Yes | Yes, with GPS fix | Yes, with GPS fix |
| Map roads and labels | Local pack, or optional authorized raster provider | Previously cached configured tiles only (not guaranteed) | Local vector map within the pack |
| Place search | Local pack or online | Coordinates only | Local named places/addresses |
| New road routes | Online (or local fallback) | No | Yes, inside pack bounds |
| Last selected trip | Saved on the phone | Can open saved route | Can open saved route |
| Route alternatives | When returned by server | Saved alternatives only | When the local graph finds a distinct alternative |
| Travel estimates | Engine estimate | Saved estimate | Distance/road-speed estimate |
| Live traffic, public transit timetable | Not implemented | Not available | Not available |

GPS is satellite-based and can operate without mobile data, although the first fix may take longer. Maps and routes are different: the app needs road/place data before it can compute unfamiliar routes offline. The APK does **not** bundle the worldwide map. Import a map of your locality before going offline. The public OpenStreetMap raster tile endpoint is disabled in 0.1.1 after access was blocked. Installed packs are rendered directly even when online. Optional authorized HTTPS raster providers can be configured with attribution; no provider is selected by default, and access errors stop further tile requests instead of being drawn as map images.

### Create an offline map for your area

The open `.offlinemap` format is a SQLite database containing vector roads/buildings/green areas/water, named places, ordinary portable B-tree extent indexes, and a directed road graph with travel-mode costs. No optional SQLite R-tree extension is required for 0.1.1 packs. Map data needs to be sourced separately. The included Python 3 tool uses only the standard library.

1. Obtain an **OpenStreetMap data extract**, not tile images. For the Philippines, Geofabrik provides regional raw data at https://download.geofabrik.de/asia/philippines.html. Use the attribution and license required by the ODbL.
2. Use a small municipality, city district or local region extract. If downloading the Philippine .osm.pbf file, install [osmium-tool](https://osmcode.org/osmium-tool/) and crop it first:

   ```bash
   # Replace the four values with YOUR area's western longitude,
   # southern latitude, eastern longitude and northern latitude.
   osmium extract -b WEST,SOUTH,EAST,NORTH --strategy=complete_ways philippines-latest.osm.pbf -o area.osm.pbf
   osmium cat area.osm.pbf -o area.osm
   ```

   Alternatively export an appropriately sized area of OSM raw data from a permitted data source directly to `area.osm`. Do not scrape tile servers. Avoid huge downloads; the builder rejects more than 350,000 raw nodes, 650,000 directed edges or a pack exceeding 180 MB, and a smaller district gives faster routes.
3. On a computer with Python 3:

   ```bash
   python tools/build_offline_map.py area.osm my-area.offlinemap --title "My local area"
   ```

4. Transfer `my-area.offlinemap` to the phone, e.g. USB or local file sharing.
5. Open the app → **Settings → Import offline map**, select the file and wait for installation. The app replaces the previous region only after validating the incoming pack. The source file on your phone is unchanged.
6. Reopen **Settings**, enable **Offline only**, and save. Disable Wi-Fi/mobile data, leave Location enabled, and search a known place inside the region. Both the origin and destination must be within the region and near an eligible mapped road. To switch regions, import another pack.

The included `tests/demo.osm` is a synthetic automated-test fixture, **not a real map or an area for navigation**.

### Map and routing accuracy

Map names are sourced from OpenStreetMap, and not every building, barangay, address, road, or administrative boundary is mapped. Local labels are derived from tagged nodes, ways and available administrative relation members; full multipolygon topology, complete administrative address hierarchy and all map styling are not implemented. At lower zoom, most small features are intentionally hidden.

Offline routing uses bounded A* over road nodes, respecting common access, one-way, highway, surface and maxspeed tags. It considers mode-specific roads and attempts a distinct alternative by penalizing the first route. It snaps endpoints to nearby eligible road nodes (up to 600 m); an exact building entrance is not guaranteed. Conditional restrictions, turn restrictions, access exceptions, ferries, road closures, elevation, traffic and transit schedules are not fully modeled. The route is an estimate, not a safety guarantee. A missing graph connection or a route exceeding the local computation budget results in a clear error instead of displaying an invented straight-line road route.

Online search and routing use Photon and Valhalla (respectively); both are based on OSM. Custom compatible HTTPS endpoints can be entered in Settings. Approximate ETA and distance are shown per returned route, not based on live traffic. These services are demo servers provided for occasional personal testing, not guaranteed production infrastructure. No automatic search-as-you-type or recurring online reroute is sent. For production, host your own services or use providers with appropriate terms, traffic, quota and coverage. For custom tile providers, also honor their separate attribution requirements.

- [OpenStreetMap copyright and attribution](https://www.openstreetmap.org/copyright)
- [OSM tile usage policy](https://operations.osmfoundation.org/policies/tiles/)
- [Photon public demo and service documentation](https://github.com/komoot/photon)
- [Valhalla routing API and demo service](https://valhalla.github.io/valhalla/start/introduction/)

## Privacy

Location is read only while the activity is visible. With online mode enabled, map tile coordinates, explicit search queries, and route endpoints may be sent over HTTPS to the configured maps, search and routing services. The GPS marker itself is not streamed to a server. Offline-only mode uses the imported map and stops new online requests; previously started requests may finish. The app stores the last trip, the local region, a bounded HTTP cache, and a limited search-result cache on the phone; use **Clear** to remove the current saved route, or clear saved search history and the installed map in Settings. There is no central account or location history database.

## Architecture

- Native Java Android Activity and canvas: no WebView, cross-platform runtime or heavyweight mapping SDK.
- GPS via Android LocationManager; preserves precision/age display; bearing arrow when movement heading is available.
- Map renderer: Web Mercator coordinates, visible raster tile requests only, HTTP disk cache, bounded decoded bitmap cache and worker threads; pan, pinch and follow mode.
- Imported pack: indexed local feature viewport queries, debounced and isolated from the UI thread; local graph and place queries.
- Routing: computed off the UI thread, at most three online alternatives, bounded local search, no fabricated routes.
- UI: white/blue default, dark mode, RGB accent, travel modes, route cards with source and time/distance, interactive destination pin and GPS marker.

## Develop and build

Prerequisites: JDK 17, Android SDK Platform 35, Android SDK Build Tools 35.0.0.

### Android Studio / Gradle

Open this repository in Android Studio, let it sync Gradle, select an emulator or connected device, and Run. Or:

```bash
# Linux/macOS
./gradlew assembleDebug
# Windows
gradlew.bat assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`.

If your environment already has the Android SDK and JDK, you can also build a debug APK without fetching any Android library dependencies or Gradle plug-ins:

```bash
# Bash and Python 3, ANDROID_HOME and JAVA_HOME configured
bash tools/build_apk.sh
```

Output: `build/manual/OfflineMap-0.1.1-debug.apk`. This compiles resources and Java, converts classes to DEX, aligns the package and signs it with a local debug keystore. Use a securely managed release signing key for distribution.

## Tests

```bash
python -m unittest discover -s tests -v
mkdir -p build/test
javac -d build/test app/src/main/java/com/chuajanice/offlinemap/Geo.java app/src/main/java/com/chuajanice/offlinemap/PortableBounds.java tests/GeoTest.java tests/PortableBoundsTest.java
java -cp build/test com.chuajanice.offlinemap.GeoTest
java -cp build/test com.chuajanice.offlinemap.PortableBoundsTest
```

These cover offline pack creation, metadata, named places, road one-way and mode eligibility, spatial indexes, distance/projection calculations, route shape decoding and remaining distance. Compile/signature verification is not the same as testing actual Android GPS, internet APIs, gestures, and offline routing on hardware.

### Device acceptance checklist

- [ ] Install on Android 8+; launcher opens without an exception.
- [ ] Grant precise location; test outdoors; turn location off/on; deny then re-grant permission.
- [ ] Verify your current location dot moves along a real walk; map follows, drag pauses follow, GPS resumes.
- [ ] Search known landmarks and detailed Philippine place names; select actual result.
- [ ] Calculate Drive/Walk/Bike routes; compare legitimate alternatives, road shape, distance, ETA.
- [ ] Pinch, drag, and overview; verify route selection changes emphasis without resetting camera.
- [ ] Switch dark/light, change accent, restart; verify persistence.
- [ ] Build and install an actual area pack; switch airplane mode on and Location back on; verify local labels, search, and a NEW offline route entirely within its coverage; test out-of-area and no-route errors.
- [ ] Reopen the app offline after a successful route; the saved route is labeled as an estimate.
- [ ] Move outside a selected route and verify off-route warning; tap Refresh.
- [ ] Verify the route panel remains responsive while a long map/route operation runs; close/reopen the app.
