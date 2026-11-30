# Log in with account

At the top of "Add Service Provider" is a group of "Log in with account · No need to fill in Key": ChatGPT, xAI / Grok, OpenRouter. Clicking on a family will first pop up the explanation panel (what will happen, what should be paid attention to), click to start logging in; after successful login, the details of this family will be opened: account, status, available models (can be refreshed), set as the main model, log out (only clear the local machine).

"Login with ChatGPT" remains as is (`core/model/chatgpt/`, authorization code + PKCE, local callback). Here are a few other account logins and the clear reasons not to do it. Native callbacks (`core/model/oauth/LoopbackCallback.kt`) and PKCE (`core/model/oauth/Pkce.kt`) are common to ChatGPT and OpenRouter.

Login, encrypted saving, refreshing, and calling each company's own interface are four separate steps. Access tokens, refresh tokens, device codes are not entered in logs, diagnostic information is not entered, and text other than user codes on the interface is not entered. Sessions JSON and API Key are placed in the same place (`provider-keys.json`) and use the same encryption.

## xAI / Grok (device code)

- Read `https://auth.x.ai/.well-known/openid-configuration`. The issuer must be `https://auth.x.ai`, the device code and token address must be https and the host must be `auth.x.ai`. If it doesn't match, it will stop and the request will not be sent to other hosts.
- The scope of device code (RFC 8628) is `openid profile email offline_access grok-cli:access api:access`. The user opens the verification page in the browser, checks the short code, and App polls for token exchange. If the host of the verification page is not in the allowed list (`auth.x.ai`, `accounts.x.ai`), the fixed official page will be opened instead.
- The client is the public login entrance of the xAI official command line tool (public client_id `b1a00492-073a-47ea-816f-4c329264a828`). This is not an application registered by xAI for MAX. xAI may restrict this usage and risk the account being restricted. The interface clearly states before logging in, and it will not happen unless you click "Continue logging in".
- Call xAI your own Responses: `https://api.x.ai/v1/responses` (`ResponsesModel`) without converting to other protocols.
- When the access token is about to expire, use the refresh token to replace it with a new one. Only one is being replaced at the same time. When the refresh is rejected and can no longer be used, the local token will be cleared and "Login has expired" will be reported.
- The login is successful but the callback is HTTP 403: This indicates that this subscription level cannot use this interface (`ModelError.AccountPlanNotAllowed`) and does not retry; both the details page and the task ending prompt to use xAI API Key instead.
- Exiting will only clear the token on this phone. The authorization in the xAI account must be disconnected by yourself in the account settings of xAI (there is no public logout available).

## OpenRouter (Official OAuth PKCE)

OpenRouter 官方给第三方应用的登录方式（文档：https://openrouter.ai/docs/use-cases/oauth-pkce），换到的是一把普通的 OpenRouter API Key。

- 本机回调：`LoopbackCallback` 在 `127.0.0.1` 上开系统挑的空闲端口，回调地址写成 `http://localhost:<端口>/auth/callback`（OpenRouter 写明本机回调任意端口都可以）。
- Open `https://openrouter.ai/auth?callback_url=…&code_challenge=…&code_challenge_method=S256&key_label=MAX&state=…` using your system browser. The verification string is newly generated every time, only on this machine.
- The callback returns `code` and `state`: If state does not match, it will return 400, and then wait; if it does not bring code or state (the user refuses on the authorization page), it will be regarded as not agreeing.
- `POST https://openrouter.ai/api/v1/auth/keys`, JSON `{code, code_verifier, code_challenge_method: "S256"}`, return `key`. 403 means code or the verification string is incorrect, or code expires (10 minutes), 400 means the verification method does not match. If an error occurs, only the status code is left, not the text. After the change is completed, the result page is returned to the browser.
- Saving method: Press OpenRouter to default to a OpenAI compatible service provider (`https://openrouter.ai/api/v1`). Key is encrypted and saved `provider-keys.json` like other API Key by `KeyCipher`; the service provider records `signIn = "openrouter"` (`providers.json` `services[].signIn`), the details are displayed as account login. The authorized one and the OpenRouter filled in by the user themselves are each from the same company (the authorized one in the list is written as "OpenRouter (account login)"). The authorization will not override the Key filled in by the user, and logging in will only update the authorized one. The column model and call are the same as those filled in Key.
- Log out and only delete the local Key, leaving the service provider, model and purpose intact; the interface prompts you to the Keys page of OpenRouter (`https://openrouter.ai/settings/keys`) to delete the one named MAX.

## Don't do it

### Claude Subscribe

Anthropic Specify OAuth only for its own applications; third-party products must use Console's API Key or cloud vendor credentials. Third parties are not allowed to App provide Claude.ai login, nor are they allowed to transfer subscription credits to their own requests. MAX Continue using Anthropic to default to API Key.

### MiniMax account

MiniMax's official documents are not provided to third parties App: OAuth do not allow third parties to register the client's entrance themselves, nor are they disclosed to third parties client_id. All account login methods that can be found must be borrowed from clients registered by other companies, MAX do not do this. MiniMax The proper way to give third-party tools in the document is Token Plan (Coding Plan) API Key, just use MiniMax to fill in Key by default in MAX.

### Google Account (Gemini)

Google does not allow third-party software to borrow OAuth clients of its own tools to access the backend. For third parties, use AI Studio or Vertex AI API Key. MAX Continue using Gemini to default to API Key.
