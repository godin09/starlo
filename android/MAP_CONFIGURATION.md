# Map, Geocoding and Routing Configuration

All endpoints can be set in three places, highest priority first:

1. **Settings screen** (stored in DataStore on the device)
2. **`local.properties`** (build-time, not committed)
3. Built-in defaults (public, keyless endpoints suitable for development only)

## local.properties keys

```properties
# Map style (MapLibre style JSON URL)
MAP_STYLE_URL=https://tiles.openfreemap.org/styles/dark
# Optional key. Put a {key} placeholder in the style URL where it belongs, e.g.
#   https://api.maptiler.com/maps/streets-v2-dark/style.json?key={key}
MAP_API_KEY=

# Geocoding (Photon-compatible: /api?q=...&lat=..&lon=..)
GEOCODER_BASE_URL=https://photon.komoot.io
GEOCODER_API_KEY=

# Valhalla routing (POST /route)
VALHALLA_BASE_URL=https://valhalla1.openstreetmap.de
VALHALLA_API_KEY=
```

These values are injected into `BuildConfig` in `:data` and are never hard-coded
in Kotlin sources. `local.properties` is git-ignored.

## Providers

| Purpose   | Development default                   | Production recommendation                 |
|-----------|---------------------------------------|-------------------------------------------|
| Tiles     | OpenFreeMap (keyless)                 | MapTiler / Stadia / self-hosted tiles     |
| Geocoding | Photon (komoot public instance)       | Self-hosted Photon or a commercial geocoder |
| Routing   | FOSSGIS Valhalla public instance      | Self-hosted Valhalla (Docker)             |

Public instances have fair-use limits. Don't use them for fleet or production
traffic.

## Self-hosting Valhalla (quick start)

```bash
docker run -dt --name valhalla -p 8002:8002 \
  -e tile_urls=https://download.geofabrik.de/europe/netherlands-latest.osm.pbf \
  ghcr.io/nilsnolde/docker-valhalla/valhalla:latest
```

Then set `VALHALLA_BASE_URL=http://<host>:8002`. For plain HTTP on a LAN host,
add that host to `app/src/main/res/xml/network_security_config.xml`.

## Renderer

The app uses MapLibre's **OpenGL ES** build (`org.maplibre.gl:android-sdk-opengl`).
Since 13.x, MapLibre's default `android-sdk` artifact renders with Vulkan, which
is missing or unreliable on many automotive head units, older phones and
emulators. To switch, change the `maplibre-android` module in
`gradle/libs.versions.toml` to `android-sdk-vulkan`.

## Location

GPS comes from the platform `LocationManager`, so Google Play services aren't
required. The app listens to the fused provider when present and to raw GPS for
high-accuracy profiles, then merges the fixes. Update rates:

| Profile   | Used by        | Interval | Min distance | Accuracy |
|-----------|----------------|----------|--------------|----------|
| DASHBOARD | Home           | 5 s      | 10 m         | balanced |
| MAP       | Live map       | 1 s      | 0 m          | high     |
| NAVIGATION| Guidance (P4)  | 1 s      | 0 m          | high     |

Updates stop about 5 s after the screen leaves the foreground.
