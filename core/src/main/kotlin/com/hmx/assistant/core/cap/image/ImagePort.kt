package com.hmx.assistant.core.cap.image

import com.hmx.assistant.core.model.GeneratedImage
import com.hmx.assistant.core.model.ImageCapabilities
import com.hmx.assistant.core.model.ImageReference
import com.hmx.assistant.core.model.ImageRequest
import com.hmx.assistant.core.model.ImageResponse

/**
 * The App side implementation of image capabilities: adjust image models, write products into the workspace, and save images in the workspace into the album.
 * Normalization of workspace paths, symbolic link checking, and file handle verification are all done by the App side; the core only recognizes `/workspace/...` such paths.
 */
interface ImagePort {
    /** The name of the currently selected image model is only used for recording. */
    val modelName: String

    /** What the current model does; the tool rejects unsupported calls before making the request. */
    val capabilities: ImageCapabilities

    /** Send a request to generate/modify the image; throw [com.hmx.assistant.core.model.ModelError] or [com.hmx.assistant.core.model.ImageError] on failure. */
    suspend fun generate(request: ImageRequest): ImageResponse

    /** Read a reference picture in the workspace; throw [com.hmx.assistant.core.model.ImageError] when the path crosses the boundary, is not a picture, or is too large. */
    suspend fun readReference(path: String): ImageReference

    /** Write a picture into the workspace `/workspace/out/images/` and return the final path and number of bytes; write it through the workspace gate without overwriting or following links. */
    suspend fun store(image: GeneratedImage, nameHint: String?, prompt: String): StoredImage

    /** Save a picture in the workspace to the album `Pictures/MAX`, return the album path and content URI. */
    suspend fun saveToGallery(path: String, name: String?): SavedImage
}

/** A picture has been written into the workspace. */
class StoredImage(val path: String, val bytes: Int, val width: Int, val height: Int)

/** A picture that has been saved to the album. */
class SavedImage(val savedAs: String, val uri: String, val bytes: Long)
