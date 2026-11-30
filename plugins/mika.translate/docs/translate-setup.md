# Page translation: How to configure the interface

The plugin itself does not come with any keys. Translate **your own OpenAI compatible interface**, three environment variables:

| Variable | Required | Description | Example |
|---|---|---|---|
| `MIKA_TRANSLATE_BASE` | Yes | Full chat/completions address | `https://ark.cn-beijing.volces.com/api/v3/chat/completions` |
| `MIKA_TRANSLATE_KEY` | Yes | That service API Key | `ark-xxxx` |
| `MIKA_TRANSLATE_MODEL` | Yes | Model name (should be able to be accessed at the above address) | `doubao-seed-2-0-mini-260428` |

## How to set in MAX

1. Open "Settings → Environment Variables".
2. Create the above three variables in sequence and fill in the values ​​as they are.
3. After creating the new environment, restart MAX to let the App process read the new environment.
4. Go back to the browser and open a foreign language page, and tell MAX "Translate this page". It will first adjust `translate` to see if the channel is open, and then start working.

## It can be used even without it

`translate` found that `MIKA_TRANSLATE_BASE` will not report an error when it is empty, but will cut the text into numbered paragraphs according to natural boundaries.
Mark `mode: segments` and hand it back, and MAX will translate it using the main model currently in the conversation. There are only three differences:

- Use the model you are using, and the page text will go through the conversation (the model service provider you usually chat with);
- Long pages will be slower;
- Quality depends on current master model.

If you don’t want the text to leave the channel you selected, just configure the three variables.

## How to write common services

| Services | BASE | MODEL |
|---|---|---|
| Volcano Ark Ark | `https://ark.cn-beijing.volces.com/api/v3/chat/completions` | `doubao-seed-2-0-mini-260428` |
| DeepSeek | `https://api.deepseek.com/chat/completions` | `deepseek-chat` |
| Tongyi Qianwen (compatibility mode) | `https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions` | `qwen-plus` |
| Wisdom spectrum | `https://open.bigmodel.cn/api/paas/v4/chat/completions` | `glm-4-flash` |
| Local Ollama | `http://127.0.0.1:11434/v1/chat/completions` | `qwen2.5` |

## Something went wrong, what are you looking at?

The `error` field in the return of `translate`:

- `api_failed` + `message` with HTTP status code and the original words of the server - most likely Key is invalid, the model name is wrong, and the balance is insufficient;
- `too_long`——If there are more than 40 paragraphs at a time, use `web_read_page` and `offset` to read in pages and turn in two times;
- `empty_text`——The text was not transmitted;
- `mode: segments`——See "Can be used without matching" above.

## Privacy

After configuring the variables, the translated words on the page will be sent to the interface you specified. The entire page of text will not be entered into the conversation record of MAX.
Nor will it be sent to MAX's master model.
