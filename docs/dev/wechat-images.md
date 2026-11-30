# WeChat picture sending and receiving

The WeChat private chat channel receives text, pictures, and multiple pictures in the same message, and can return pictures explicitly exported by tasks. The picture still belongs to the original channel task and no new running state machine is created.

## receive

`WechatMessage.userContent()` Merge text content and preserve the original order of the image list. If a message containing only text items references an image, the image will be taken out from `ref_msg.message_item` and imported together with this question. If the message itself contains an attachment, only this attachment will be processed; if there is only a reference number, the original image will be searched among the 512 most recently registered source records of the same WeChat binding and session. The original message is registered according to `message_id` (if missing, the first non-empty item level `msg_id` is registered), and the citation is matched according to `svr_id` (if missing, the quoted item level is `msg_id`). When importing, the path, size and SHA-256 are saved atomically; after restarting, the file is checked before handing it over to the task. If the original image is missing or has changed, please resend it. `WechatChannel` Verify the currently bound personal private chat first, and check the message to remove duplicate ledgers before downloading; do not accept group messages. `WechatApi.downloadImage()` Download from WeChat CDN and decrypt according to the AES-128-ECB / PKCS#7 rules of iLink.

The host `StoredWechatImages` temporarily stores pictures one by one, and after Android decoding boundary checking and necessary scaling processing, calls the existing `Attachments.withTaskFiles` to import the current thread workspace. Attachments still use the `AttachmentLines` format, so new tasks, challenge answers, persistent queues, and `read_file` all reuse the original path. When the main model does not support images, `read_file` clarify the limitations of feedback capabilities based on existing logic.

After the entire batch of images is successfully imported, they are first written atomically into the WeChat pending ledger, then handed over to the task, and finally the cursor is advanced. Replay pending uses the original workspace path and does not download repeatedly; the task is permanently registered before the message is confirmed. If the download or import fails, an independent failure notification will be written, and the message will not degrade into a text task with missing images. Old imports during pause, rebind or stop will roll back the current batch of files.

The local resource limit of MAX is: each message has a maximum of 8 pictures, and each downloaded picture has a maximum of 10 MiB; this is the limit of the client, not the limit of the WeChat server. Inbound images must be decodable by Android, with a maximum of 64 original pixels MiPixels, and bounded sampling during decoding; the image assigned to the task must have a maximum of 5 MiB and a longest side of 4096 pixels. Normal PNG/JPEG/WebP retains the original bytes when no adjustment is needed; GIF is imported as a static image. The WeChat media reference and key do not write the task prompt word, CDN request without Bot authentication.

## Reply

The screenshots requested by the user can be saved as PNG in the workspace using `phone_screenshot` / `web_screenshot` / `savePath`, and then exported by calling the existing `share_file`. Master models without visual capabilities can also save screenshots; screenshot protection and screen access control are consistent with the original tool.

`TaskService` Picks images from the actual `SharedFile` export record of this run and does not parse any file paths in the final answer. `ResultDelivery` First persist the independent delivery records of text and each picture, and then send them one by one. `WechatChannel` Only read MediaStore export URI, check size and existing SHA-256, then call `getuploadurl`, upload encrypted image, re-verify binding status, and send `image_item` via `sendmessage`.

Failure to upload is recorded as Failed; when the image message has been sent but the response is uncertain, it is recorded as Uncertain. During recovery, only Pending items will be sent, and Delivered or Uncertain items will not be sent repeatedly; if any picture fails or is uncertain, the entire batch of results will not be recorded as delivered. The images themselves are up to 10 MiB each; valid image formats are checked by content signature.

## Verification entry

- Core: `WechatImagesTest` Verify encrypted interoperability, CDN upload and download, media request construction, authentication isolation, size limit and cancellation; `ScreenshotExportTest` verify screenshot preservation and protection.
- App JVM: `WechatImageFilesTest`, `WechatImageChannelTest` verify real file import, message replay, failure notification, binding change and image reply; `ResultDeliveryTest`, `FileOutboxStoreTest`, `RunRecoveryTest` cover independent delivery and restart recovery.
- Devices: `WechatImagePreparationTest` Check Android picture decoding and sampling. This test is only compiled when there is no device, and does not represent actual running.
- WeChat joint debugging: I send a single picture or text to multiple pictures via private chat and let MAX read it; request a screenshot and send it back; pause/change bundles during downloading; test failure and restart recovery. Real binding and mobile phone required, MockWebServer testing does not replace this acceptance.

协议依据是腾讯官方插件 [Tencent/openclaw-weixin](https://github.com/Tencent/openclaw-weixin/tree/0ad1ae91347a938f52f1e4e2abd6dcda51e05f9e) 的 [协议文档](https://github.com/Tencent/openclaw-weixin/blob/0ad1ae91347a938f52f1e4e2abd6dcda51e05f9e/docs/protocol_zh_CN.md)、上传/下载及图片消息构造实现。MAX 使用自身 Kotlin 客户端对接，无新增 OpenClaw 运行时依赖。
