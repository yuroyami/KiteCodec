package io.github.yuroyami.kiteffmpeg

import kotlin.jvm.JvmInline

/**
 * One option that an FFmpeg component accepts, as [FFmpeg.options] reads it from FFmpeg's own option
 * table at run time (#44). Pass [name] with a value where KiteFFmpeg takes FFmpeg options by name,
 * such as [io.github.yuroyami.kiteffmpeg.dsl.DemuxOptions.options].
 *
 * Only FFmpeg makes these values, so the constructor is internal. It is a plain class and not a
 * data class, so a later property adds members and removes none.
 */
public class FFmpegOption internal constructor(
    /** The option's name, as FFmpeg takes it. */
    public val name: String,
    /** FFmpeg's one-line help text, or an empty string when FFmpeg gives none. */
    public val help: String,
    /** The kind of value the option holds. When [isArray] is true, the kind of each element. */
    public val type: FFmpegOptionType,
    /**
     * True when the option belongs to the component itself, false when it belongs to the context
     * that the component runs in, such as the format context of a demuxer.
     */
    public val isPrivate: Boolean,
    /**
     * The default value as text that FFmpeg accepts back for this option, or null when FFmpeg
     * declares none. A duration is in seconds, a rational is `num/den`, and a pixel or sample
     * format is its name.
     */
    public val defaultValue: String?,
    /** The smallest value FFmpeg accepts. It means something only for a numeric [type]. */
    public val min: Double,
    /** The largest value FFmpeg accepts. It means something only for a numeric [type]. */
    public val max: Double,
    /** True when the option holds a list of [type] values. */
    public val isArray: Boolean,
    /** True when FFmpeg marks the option deprecated. */
    public val isDeprecated: Boolean,
    /** True when FFmpeg only reports the option and refuses a value for it. */
    public val isReadOnly: Boolean,
    /**
     * The named values the option accepts, such as the flags of `fflags`, in FFmpeg's order. Empty
     * when the option has none.
     */
    public val constants: List<FFmpegOptionConstant>,
) {
    override fun equals(other: Any?): Boolean =
        other is FFmpegOption && name == other.name && help == other.help && type == other.type &&
            isPrivate == other.isPrivate && defaultValue == other.defaultValue && min == other.min &&
            max == other.max && isArray == other.isArray && isDeprecated == other.isDeprecated &&
            isReadOnly == other.isReadOnly && constants == other.constants

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + help.hashCode()
        result = 31 * result + type.hashCode()
        result = 31 * result + isPrivate.hashCode()
        result = 31 * result + (defaultValue?.hashCode() ?: 0)
        result = 31 * result + min.hashCode()
        result = 31 * result + max.hashCode()
        result = 31 * result + isArray.hashCode()
        result = 31 * result + isDeprecated.hashCode()
        result = 31 * result + isReadOnly.hashCode()
        result = 31 * result + constants.hashCode()
        return result
    }

    override fun toString(): String =
        "FFmpegOption(name=$name, help=$help, type=$type, isPrivate=$isPrivate, defaultValue=$defaultValue, " +
            "min=$min, max=$max, isArray=$isArray, isDeprecated=$isDeprecated, isReadOnly=$isReadOnly, " +
            "constants=$constants)"
}

/**
 * A named value that an [FFmpegOption] accepts, such as `genpts` for `fflags`. Pass [name] as the
 * option's value. Only FFmpeg makes these values, so the constructor is internal.
 */
public class FFmpegOptionConstant internal constructor(
    /** The name to pass as the option's value. */
    public val name: String,
    /** FFmpeg's one-line help text, or an empty string when FFmpeg gives none. */
    public val help: String,
    /** The number FFmpeg stores for [name]. For a flags option, the bit or bits it sets. */
    public val value: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is FFmpegOptionConstant && name == other.name && help == other.help && value == other.value

    override fun hashCode(): Int = (name.hashCode() * 31 + help.hashCode()) * 31 + value.hashCode()

    override fun toString(): String = "FFmpegOptionConstant(name=$name, help=$help, value=$value)"
}

/**
 * The kind of value an [FFmpegOption] holds, named as FFmpeg's help output names it (`int`,
 * `string`, `duration`, ...). A type that a later FFmpeg adds and KiteFFmpeg does not know yet is
 * `unknown`.
 */
@JvmInline
public value class FFmpegOptionType(public val name: String) {
    public companion object {
        public val Flags: FFmpegOptionType = FFmpegOptionType("flags")
        public val Int: FFmpegOptionType = FFmpegOptionType("int")
        public val Int64: FFmpegOptionType = FFmpegOptionType("int64")
        public val Unsigned: FFmpegOptionType = FFmpegOptionType("unsigned")
        public val UInt64: FFmpegOptionType = FFmpegOptionType("uint64")
        public val Double: FFmpegOptionType = FFmpegOptionType("double")
        public val Float: FFmpegOptionType = FFmpegOptionType("float")
        public val String: FFmpegOptionType = FFmpegOptionType("string")
        public val Rational: FFmpegOptionType = FFmpegOptionType("rational")
        public val Binary: FFmpegOptionType = FFmpegOptionType("binary")
        public val Dictionary: FFmpegOptionType = FFmpegOptionType("dictionary")
        public val ImageSize: FFmpegOptionType = FFmpegOptionType("image_size")
        public val VideoRate: FFmpegOptionType = FFmpegOptionType("video_rate")
        public val PixelFormat: FFmpegOptionType = FFmpegOptionType("pix_fmt")
        public val SampleFormat: FFmpegOptionType = FFmpegOptionType("sample_fmt")

        /** A time span. [FFmpegOption.defaultValue] gives it in seconds. */
        public val Duration: FFmpegOptionType = FFmpegOptionType("duration")
        public val Color: FFmpegOptionType = FFmpegOptionType("color")
        public val ChannelLayout: FFmpegOptionType = FFmpegOptionType("channel_layout")
        public val Boolean: FFmpegOptionType = FFmpegOptionType("boolean")
        public val Unknown: FFmpegOptionType = FFmpegOptionType("unknown")
    }
}
