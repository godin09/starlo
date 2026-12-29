pragma Singleton
import QtQuick

// Single source of truth for the infotainment palette.
//   Light mode: "Plum Glow"  (previews/palette-preview-v5.png, mode-preview-light.png)
//   Dark mode:  "Night Indigo" (between mode-preview-dark.png and the Pi photo), for night driving.
// Toggle with Theme.dark (the sun/moon switch in the status strip). Every
// screen reads its colours from here, so the whole UI switches together.
QtObject {
    property bool dark: false
    property int novaSkin: 0      // AI Mic face: 0 Orbit, 1 Pixel, 2 Bloom (Settings)
    // Background behind every page (Settings > Background, saved by uiSettings):
    //   "plain" theme colour, "silk" ribbon + album tint (Media look), "aurora", "sunset",
    //   "album" current cover, "picture" = backdropImage from the Pictures/Visteon folder.
    property string backdrop: "plain"
    property string backdropImage: ""
    readonly property bool seeThrough: backdrop !== "plain"
    function pick(lightValue, darkValue) { return dark ? darkValue : lightValue }

    // ---- Surfaces -------------------------------------------------------
    readonly property color bg:               pick("#8A2A78", "#1E1634")
    readonly property real  grainOpacity:     pick(0.25, 0.18)
    readonly property color panel:            Qt.rgba(panelSolid.r, panelSolid.g, panelSolid.b, seeThrough ? pick(0.50, 0.58) : pick(0.78, 0.88))
    readonly property color panelSolid:       pick("#260824", "#271D42")
    readonly property color panelBorder:      pick("#29EEE3B0", "#24F2E6B8")
    readonly property color overlay:          pick("#E6260824", "#EB271D42")
    readonly property color overlayBorder:    pick("#33EEE3B0", "#2EF2E6B8")
    readonly property color mapFrame:         pick("#47EEE3B0", "#38F2E6B8")
    readonly property color card:             pick("#3C1838", "#32264F")
    readonly property color track:            pick("#24EEE3B0", "#1FF2E6B8")
    readonly property color tabBar:           Qt.rgba(panelSolid.r, panelSolid.g, panelSolid.b, seeThrough ? pick(0.58, 0.66) : pick(0.78, 0.88))
    readonly property color tabSelected:      pick("#21EEE3B0", "#1CF2E6B8")
    readonly property color tabSelectedBorder:pick("#59EEE3B0", "#4DF2E6B8")
    readonly property color dialog:           pick("#3A0F35", "#2C2148")
    readonly property color scrim:            pick("#D91E061C", "#E60E0A1C")
    readonly property color mapPlaceholder:   Qt.rgba(pick(0.227, 0.102), pick(0.063, 0.078), pick(0.204, 0.188), seeThrough ? 0.5 : 1)   // #3A1034 / #1A1430, only when the map is unavailable

    // ---- Glow (icons) ---------------------------------------------------
    readonly property color glowColor:        icon
    readonly property real  glowBlur:         pick(7, 9)   // px, Canvas shadowBlur on icons

    // ---- Controls -------------------------------------------------------
    readonly property color buttonFill:       pick("#4A1C45", "#382B57")
    readonly property color buttonPressed:    pick("#5E2A58", "#463868")
    readonly property color buttonDisabled:   pick("#331230", "#241B3A")
    readonly property color selectedFill:     pick("#5B2C56", "#433563")
    readonly property color dangerFill:       pick("#6B2230", "#5C2236")
    readonly property color answerFill:       pick("#1F6B52", "#1B5A46")   // call answer button
    readonly property color rejectFill:       pick("#8A2B3B", "#7A2434")   // call reject / end button

    // ---- Text and icons -------------------------------------------------
    readonly property color textPrimary:      pick("#F6EFD2", "#F3ECD6")
    readonly property color icon:             pick("#EEE3B0", "#F2E6B8")
    readonly property color textSecondary:    pick("#B8EEE3B0", "#B3F2E6B8")
    readonly property color label:            pick("#9EEEE3B0", "#94F2E6B8")
    readonly property color textMuted:        pick("#80EEE3B0", "#75F2E6B8")
    readonly property color textOnAccent:     pick("#260824", "#1E1634")

    // ---- Accents and states ---------------------------------------------
    readonly property color accentGold:       pick("#FFC46B", "#FFB45C")   // active state, fuel
    readonly property color accentEmerald:    pick("#7EE8C0", "#6FE3B8")   // battery, healthy state
    readonly property color accentSky:        pick("#9AD8FF", "#86CCF5")   // temperature
    readonly property color stateOk:          accentEmerald
    readonly property color stateInfo:        textSecondary
    readonly property color stateWarning:     accentGold
    readonly property color stateError:       pick("#FF7A7A", "#FF6B6B")

    // ---- Geometry -------------------------------------------------------
    readonly property int radius:             14
    readonly property int radiusSmall:        10
    readonly property int gap:                14
    readonly property int statusBarHeight:    44
    readonly property int tabBarHeight:       62
    readonly property int touchMin:           48

    // ---- Typography (bundled DejaVu TTFs) -------------------------------
    readonly property string fontDisplay:     "DejaVu Sans"
    readonly property string fontNumeric:     "DejaVu Sans Mono"
    readonly property real  captionSpacing:   1.6

    // ---- Legacy names -----------------------------------------------------
    // Still referenced by the unused legacy cluster components
    // (components/*, views/*). Mapped onto the current palette so those
    // files keep resolving; new code should use the names above.
    readonly property color bgPureBlack:      bg
    readonly property color cardSurface:      panelSolid
    readonly property color cardSurfaceLight: card
    readonly property color cardBorder:       panelBorder
    readonly property color cardBorderActive: tabSelectedBorder
    readonly property color accentAmber:      accentGold
    readonly property color accentCyan:       accentGold
    readonly property color alertRed:         stateError
    readonly property color alertAmber:       stateWarning
    readonly property int screenWidth:        1024
    readonly property int screenHeight:       600
    readonly property int topBarHeight:       48
    readonly property int bottomDockHeight:   68
    readonly property int mainContentHeight:  484
    readonly property int leftZoneWidth:      320
    readonly property int centerZoneWidth:    384
    readonly property int rightZoneWidth:     320
}
