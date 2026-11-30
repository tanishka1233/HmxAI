# Desktop check "Login with ChatGPT"

Before using the mobile phone, first clear the OpenAI side on the computer (macOS). This check uses the same set of codes as App: login at `core/src/main/kotlin/com/hmx/assistant/core/model/chatgpt/`, model list at `ModelCatalog`, call at `ResponsesModel`; entry at `core/src/chatgptCheck/`, do not enter App.

## command

In the repository root directory:

```
./gradlew :core:chatgptSignInCheck
```

Optional parameters:

- `-Ptimeout=<秒>`:等浏览器回调多久,默认 300(5 分钟)。
- `-Pmodel=<slug>`: Specify which model to use; if not written, select the first inference model from the list (if not, select the first one).
- `-Pkeep`: Save the login when finished (see "Privacy" below).

## what will happen

1. Create a directory in `~/.mika-dev/chatgpt-check/` (permission 0700), the local machine ID and the registered client_id are recorded in host.json; run again and use the same registration, which is the same as App. The first run will register a new client.
2. Turn on callback monitoring on 127.0.0.1, print the authorization address and open it with the default browser (if it cannot be opened, copy the address yourself).
3. Log in to the ChatGPT account in the browser and agree to the authorization. The terminal appears in sequence: callback received, token exchange, ID token verification, `chatgpt.tokens.use.direct` granted, as well as the granted permissions, email address, and token validity period.
4. List models (slug and display names).
5. Use a model to send "Reply with the single word: pong" once, and print the answer and dosage.
6. Tool call round trip: the model calls `get_time`, returns the result to it as function_call_output, and prints the final answer; at the same time, it indicates whether there is encryption thought to be played back with the call (store:false).
7. Exchange the refresh token for a new token.
8. The last is the summary: each step is ✓ or ✗, sometimes ✗ the process exits with non-zero (Gradle will display BUILD FAILED, just look at the summary above).

Common mistakes will be adulterous, for example: `subscription_sharing_user_not_eligible` (account packages and regions do not allow the use of credit in other App), `usage_limit_exceeded` (the credit reaches the upper limit), `unsupported_capability` (which item in the request will be written), `access_denied` (cancel on the authorization page), client_id inconsistent (delete clientId in host.json come again).

If you want to just check whether the startup is normal, you can `-Ptimeout=5`: print the authorization address, open the browser and time out in 5 seconds.

## Privacy

- Access tokens, refresh tokens, authorization codes, and ID tokens will not be printed. The authorization address does not contain the ID token.
- The default token is only in the memory of this run and will be lost when the process exits.
- Add `-Pkeep` to write `~/.mika-dev/chatgpt-check/session.json` (permission 0600); only use the email in it as the login prompt next time you run it. Delete this file if it is no longer needed.
- These files are in the home directory, not in the warehouse.
