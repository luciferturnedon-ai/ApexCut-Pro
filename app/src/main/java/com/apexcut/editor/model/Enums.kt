package com.apexcut.editor.model

import kotlinx.serialization.Serializable

@Serializable
enum class TrackType {
    VIDEO,
    AUDIO
}

@Serializable
enum class MediaType {
    VIDEO,
    AUDIO,
    IMAGE,
    TEXT,
    COLOR_MATTE,
    DEMO_PATTERN
}

@Serializable
enum class ToolMode(val label: String, val shortcut: String) {
    SELECT("Select", "V"),
    TRACK_SELECT("Track Forward", "A"),
    RIPPLE("Ripple Trim", "B"),
    RAZOR("Razor", "C"),
    SLIP("Slip", "Y"),
    PEN("Keyframe Pen", "P"),
    HAND("Hand", "H"),
    TYPE("Type", "T")
}

@Serializable
enum class BlendMode(val label: String, val shaderIndex: Int) {
    NORMAL("Normal", 0),
    SCREEN("Screen", 1),
    MULTIPLY("Multiply", 2),
    OVERLAY("Overlay", 3),
    ADD("Linear Dodge (Add)", 4),
    DARKEN("Darken", 5),
    LIGHTEN("Lighten", 6)
}

@Serializable
enum class TransitionType(val label: String, val shaderIndex: Int) {
    NONE("None", 0),
    CROSS_DISSOLVE("Cross Dissolve", 1),
    DIP_TO_BLACK("Dip to Black", 2),
    DIP_TO_WHITE("Dip to White", 3),
    SLIDE_LEFT("Slide Left", 4),
    SLIDE_RIGHT("Slide Right", 5),
    WIPE_LEFT("Linear Wipe", 6),
    ZOOM_IN("Zoom Dissolve", 7)
}

@Serializable
enum class TimeInterpolationMode(val label: String, val shortLabel: String, val description: String) {
    FRAME_SAMPLING(
        "Frame Sampling",
        "Sampling",
        "Repeats or drops nearest frames (fastest, sharp/choppy)"
    ),
    FRAME_BLENDING(
        "Frame Blending",
        "Blending",
        "GPU cross-blends adjacent frames for smoother motion"
    ),
    OPTICAL_FLOW(
        "Optical Flow",
        "Opt. Flow",
        "GPU bidirectional motion-vector warping for silky Premiere-style slow-mo"
    )
}

@Serializable
enum class KeyframeInterpolation(val label: String) {
    LINEAR("Linear"),
    EASE_IN("Ease In"),
    EASE_OUT("Ease Out"),
    BEZIER("Easy Ease")
}

@Serializable
enum class TextAnimationType(val label: String) {
    NONE("None"),
    FADE("Fade In/Out"),
    SLIDE_UP("Slide Up"),
    POP_SCALE("Pop Scale"),
    TYPEWRITER("Typewriter")
}

@Serializable
enum class ColorLookPreset(val label: String) {
    NONE("None"),
    CINEMATIC_TEAL_ORANGE("Teal & Orange"),
    MOODY_FILM("Moody Film"),
    VIVID_POP("Vivid Pop"),
    WARM_SUNSET("Warm Sunset"),
    COLD_THRILLER("Cold Thriller"),
    BLACK_AND_WHITE("Noir B&W"),
    VINTAGE_FADED("Vintage Fade")
}

@Serializable
enum class WorkspacePreset(val label: String) {
    EDITING("Editing"),
    COLOR("Color"),
    EFFECTS("Effects"),
    AUDIO("Audio"),
    GRAPHICS("Graphics")
}

@Serializable
enum class LeftPanelTab(val label: String) {
    PROJECT("Project"),
    EFFECTS("Effects"),
    TRANSITIONS("Transitions"),
    GRAPHICS("Graphics"),
    AUDIO_FX("Audio FX")
}

@Serializable
enum class InspectorTab(val label: String) {
    MOTION("Motion"),
    SPEED("Speed"),
    COLOR("Color"),
    FX("FX & Key"),
    AUDIO("Audio"),
    TEXT("Text")
}

@Serializable
enum class PlaybackQuality(val label: String, val divisor: Int) {
    FULL("Full", 1),
    HALF("1/2", 2),
    QUARTER("1/4", 4)
}

@Serializable
enum class MarkerColor(val argbHex: Long, val label: String) {
    GREEN(0xFF22C55E, "Green"),
    BLUE(0xFF3B82F6, "Blue"),
    AMBER(0xFFF59E0B, "Amber"),
    RED(0xFFEF4444, "Red"),
    PURPLE(0xFFA855F7, "Purple"),
    CYAN(0xFF06B6D4, "Cyan")
}
