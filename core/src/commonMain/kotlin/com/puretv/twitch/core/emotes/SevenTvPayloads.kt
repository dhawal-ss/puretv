package com.puretv.twitch.core.emotes

import com.puretv.twitch.core.model.ChannelEmote
import com.puretv.twitch.core.model.EmoteProvider
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// 7TV's emote payloads carry every emote's full metadata (owner, host files in four
// sizes and formats, tags). A big channel's runs to megabytes, and decoding it into a
// JsonObject tree held all of that in memory at once, which low-RAM phones and TVs
// could not spare. These keep only the fields an emote needs; the rest is skipped
// while parsing.

/** The `/v3/users/twitch/{id}` answer: the channel's active set, or null when it has none. */
@Serializable
internal class SevenTvUserDto(
    @SerialName("emote_set") val emoteSet: SevenTvEmoteSetDto? = null,
)

/** An emote set (`/v3/emote-sets/{id}`, or a user's active one). 7TV sends `emotes: null` for an empty set. */
@Serializable
internal class SevenTvEmoteSetDto(
    val id: String? = null,
    @Serializable(with = SevenTvEmoteListSerializer::class) val emotes: List<SevenTvEmoteDto>? = null,
)

/** One emote in a set: the set's name for it, its active-emote flags and the emote's own data. */
@Serializable
internal class SevenTvEmoteDto(
    val id: String? = null,
    val name: String? = null,
    val flags: Int? = null,
    val data: SevenTvEmoteDataDto? = null,
)

@Serializable
internal class SevenTvEmoteDataDto(
    val animated: Boolean? = null,
    val flags: Int? = null,
)

/**
 * A list of emotes that skips malformed entries instead of failing the whole set
 * (audit L6). Each entry is read on its own, so one odd emote costs only itself.
 */
internal object SevenTvEmoteListSerializer : KSerializer<List<SevenTvEmoteDto>> {
    private val element = SevenTvEmoteDto.serializer()
    private val list = ListSerializer(element)
    override val descriptor: SerialDescriptor = list.descriptor

    override fun deserialize(decoder: Decoder): List<SevenTvEmoteDto> {
        val json = (decoder as? JsonDecoder)?.json ?: return list.deserialize(decoder)
        val out = ArrayList<SevenTvEmoteDto>()
        val entries = decoder.beginStructure(descriptor)
        while (true) {
            val index = entries.decodeElementIndex(descriptor)
            if (index == CompositeDecoder.DECODE_DONE) break
            // One entry's tree at a time, then dropped: never the whole set's.
            val raw = entries.decodeSerializableElement(descriptor, index, JsonElement.serializer())
            try {
                out += json.decodeFromJsonElement(element, raw)
            } catch (_: IllegalArgumentException) {
                // SerializationException included: a malformed entry is skipped.
            }
        }
        entries.endStructure(descriptor)
        return out
    }

    override fun serialize(encoder: Encoder, value: List<SevenTvEmoteDto>) = list.serialize(encoder, value)
}

private val sevenTvJson = Json { ignoreUnknownKeys = true }

/** The emote, or null when the entry lacks an id or a name. */
internal fun SevenTvEmoteDto.toChannelEmote(): ChannelEmote? {
    val id = id?.takeIf { it.isNotEmpty() } ?: return null
    val name = name ?: return null
    val animated = data?.animated ?: false
    // 7TV marks overlays two ways across its API surface: the active-emote
    // `flags` bit 0, or the emote `data.flags` bit 8 (256). Treat either as zero-width.
    val zeroWidth = ((flags ?: 0) and 0x1) != 0 || ((data?.flags ?: 0) and 0x100) != 0
    return ChannelEmote(
        id = id,
        name = name,
        // 3x (96 px tall) is already more than any chat draws: about 80 px on a phone,
        // 72 px at most on desktop. WebP for every emote: 7TV has no PNG of an animated
        // one, and a still's WebP is smaller than its PNG.
        url = "https://cdn.7tv.app/emote/$id/3x.webp",
        provider = EmoteProvider.SEVENTV,
        animated = animated,
        zeroWidth = zeroWidth,
        // The first frame on its own, a few KB where the animation can run to almost
        // 2 MB: what to load when animation is turned off.
        staticUrl = if (animated) "https://cdn.7tv.app/emote/$id/3x_static.webp" else null,
    )
}

/** The emotes in [set], skipping entries without an id or a name. */
internal fun sevenTvEmotes(set: SevenTvEmoteSetDto?): List<ChannelEmote> =
    set?.emotes.orEmpty().mapNotNull { it.toChannelEmote() }

/** An active-emote object as the EventAPI pushes it; throws when it is not a usable emote. */
internal fun JsonObject.toSevenTvEmote(): ChannelEmote =
    sevenTvJson.decodeFromJsonElement(SevenTvEmoteDto.serializer(), this).toChannelEmote()
        ?: throw IllegalArgumentException("7TV emote without an id or a name")
