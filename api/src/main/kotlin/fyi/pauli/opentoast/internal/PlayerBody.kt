/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package fyi.pauli.opentoast.internal

import com.destroystokyo.paper.profile.PlayerProfile
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.profile.PlayerTextures
import java.awt.image.BufferedImage
import java.net.URL
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

internal object PlayerBody {
    const val WIDTH = 16
    const val HEIGHT = 32
    const val SCALE = 22 / 32f

    const val X = 9
    const val TOP = 5

    const val FIRST_ROW = ''
    private const val PIXEL_BACK = ''
    private const val STEP = ''
    private const val ROW_REWIND = ''

    private const val GLYPH_ADVANCE = (0.5f + SCALE).toInt() + 1

    val advances = mapOf(
        PIXEL_BACK to SCALE - GLYPH_ADVANCE,
        STEP to SCALE,
        ROW_REWIND to -WIDTH * SCALE,
    )

    private val FONT = Key.key(NAMESPACE, "body")

    private const val OVERLAY_ALPHA = 26
    private const val OPAQUE = 0xFF000000.toInt()

    private val http = HttpClient.newBuilder()
        .connectTimeout(10.seconds.toJavaDuration())
        .build()

    private val cache = ConcurrentHashMap<String, CompletableFuture<Component>>()

    fun load(profile: PlayerProfile): CompletableFuture<Component> {
        val completed = if (profile.hasTextures()) CompletableFuture.completedFuture(profile) else profile.update()

        return completed.thenCompose { full ->
            val skin = full.textures.skin ?: error("${full.name} has no skin")
            val slim = full.textures.skinModel == PlayerTextures.SkinModel.SLIM
            val key = "$skin $slim"

            val body = cache.computeIfAbsent(key) {
                download(skin).thenApply { image -> render(front(image, slim)) }
            }
            body.whenComplete { _, error -> if (error != null) cache.remove(key, body) }
            body
        }
    }

    private fun download(url: URL): CompletableFuture<BufferedImage> {
               val request = HttpRequest.newBuilder(url.toURI())
            .timeout(30.seconds.toJavaDuration())
            .build()

        return http.sendAsync(request, BodyHandlers.ofByteArray()).thenApply { response ->
            check(response.statusCode() == 200) { "GET $url returned ${response.statusCode()}" }
            val image = ImageIO.read(response.body().inputStream()) ?: error("$url is not an image")
            check(image.width == 64 && image.height in setOf(32, 64)) { "$url is ${image.width}x${image.height}, not a skin" }
            image
        }
    }

    private fun front(skin: BufferedImage, slim: Boolean): BufferedImage {
        val front = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val arm = if (slim) 3 else 4

        fun face(u: Int, v: Int, width: Int, height: Int, x: Int, y: Int, overlay: Boolean = false, mirror: Boolean = false) {
            for (dy in 0 until height) {
                for (dx in 0 until width) {
                    val sourceX = if (mirror) u + width - 1 - dx else u + dx
                    val argb = skin.getRGB(sourceX, v + dy)

                    if (!overlay) {
                        front.setRGB(x + dx, y + dy, argb or OPAQUE)
                    } else if (argb ushr 24 >= OVERLAY_ALPHA) {
                        front.setRGB(x + dx, y + dy, argb)
                    }
                }
            }
        }

        face(8, 8, 8, 8, 4, 0)
        face(20, 20, 8, 12, 4, 8)
        face(44, 20, arm, 12, 4 - arm, 8)
        face(4, 20, 4, 12, 4, 20)

        if (skin.height == 32) {
            face(44, 20, arm, 12, 12, 8, mirror = true)
            face(4, 20, 4, 12, 8, 20, mirror = true)
        } else {
            face(36, 52, arm, 12, 12, 8)
            face(20, 52, 4, 12, 8, 20)

            face(20, 36, 8, 12, 4, 8, overlay = true)
            face(44, 36, arm, 12, 4 - arm, 8, overlay = true)
            face(52, 52, arm, 12, 12, 8, overlay = true)
            face(4, 36, 4, 12, 4, 20, overlay = true)
            face(4, 52, 4, 12, 8, 20, overlay = true)
        }

        face(40, 8, 8, 8, 4, 0, overlay = true)
        return front
    }

    private fun render(front: BufferedImage): Component {
        val builder = Component.text().font(FONT)
        val run = StringBuilder()
        var color: TextColor? = null

        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val argb = front.getRGB(x, y)
                if (argb ushr 24 == 0) {
                    run.append(STEP)
                    continue
                }

                val pixel = TextColor.color(argb and 0xFFFFFF)
                if (pixel != color && run.isNotEmpty()) {
                    builder.append(Component.text(run.toString(), color))
                    run.clear()
                }
                color = pixel
                run.append(FIRST_ROW + y).append(PIXEL_BACK)
            }
            run.append(ROW_REWIND)
        }

        builder.append(Component.text(run.toString(), color))
        return builder.build()
    }
}
