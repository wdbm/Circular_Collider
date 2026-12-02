# Live vehicle positions

Circular Collider provides an optional SPTrans vehicle-position overlay. The offline interface is the default. Select `Live`, beside `More…`, to connect; select `Stop live` to stop requests and clear bus markers. A missing token opens a masked entry dialogue. Cancelling the dialogue leaves live mode off.

## Controls and observations

Live mode queries the selected route in all API directions. It does not infer direction codes from GTFS identifiers. The offline direction selector continues to control the route shape and timetable. `All routes` adds offline paths; it does not expand live polling to other routes. Planning date and time affect timetable estimates only; vehicle observations always describe current conditions.

Rectangular `B` markers identify buses and remain distinct from numbered stop markers. Select the live status, or `More…` → `Live vehicles…`, for vehicle identifiers, provider destination labels, observation ages and coordinates. The details dialogue is a snapshot at opening. Live updates preserve map pan and zoom and do not modify stop selection, saved stops or timetable calculations.

Observations become stale after 90 seconds and are removed after 300 seconds. Stale map markers include a text age label. Status ages are refreshed every ten seconds. Missing, malformed or implausibly future-dated observations are not displayed as current positions. An empty response does not establish that a route is not operating.

## Credentials

Specify the application token from SPTrans `Meus Aplicativos` → `Chave`. Manage a stored token under `More…` → `Live token…`. A replacement can be saved without connecting when live mode is off. Deleting a token stops live mode. The token is not prefilled into the entry field, included in saved activity state, exposed to autofill or shown in screenshots of the dialogue.

The token is encrypted with AES-GCM and an Android Keystore key. Backup and device-transfer rules exclude the encrypted preferences. Network session cookies remain in memory. The client sends credentials only to the official HTTPS API, rejects redirects and uses bounded response sizes and timeouts. Error messages omit request URLs, response bodies and credentials.

The optional desktop `token.txt` file is independent of the Android application and is not supplied. Restrict a locally created file to owner-only permissions with `chmod 600 token.txt`. The filename has a `.gitignore` exclusion and must also be excluded from shared project archives. It is not copied into assets or the APK. The desktop check at `test_api_access.py` accepts surrounding whitespace, trailing LF/CRLF newlines and a UTF-8 BOM.

## Requests and lifecycle

The [SPTrans access guide](https://www.sptrans.com.br/desenvolvedores/api-do-olho-vivo-guia-de-referencia/) requires a developer account, email confirmation and an application registration. The client uses `https://api.olhovivo.sptrans.com.br/v2.1` and the [documented endpoints](https://www.sptrans.com.br/desenvolvedores/api-do-olho-vivo-guia-de-referencia/documentacao-api/):

|Request                           |Purpose                                                                  |
|----------------------------------|-------------------------------------------------------------------------|
|`POST /Login/Autenticar?token=…`  |Authenticate and retain the session cookie.                              |
|`GET /Linha/Buscar?termosBusca=…` |Resolve exact route and variant matches to direction-specific line codes.|
|`GET /Posicao/Linha?codigoLinha=…`|Retrieve vehicle coordinates and UTC observation timestamps.             |

Requests run on a background worker, with a 20-second delay between successful polls. Network failures, HTTP 429 and server errors use increasing delays up to 160 seconds. Authentication rejection and other non-retryable HTTP errors pause automatic retries. Replace the token or switch live mode off and on to retry. An expired session triggers one reauthentication attempt.

Backgrounding the activity cancels polling and clears displayed observations. Returning to an enabled live view starts a fresh session. Rotation retains the live-mode choice; a fresh launch defaults to offline mode. Route changes cancel outstanding work, clear old markers and resolve the new route. Results from superseded requests cannot update the interface.

## Validation limits

Deterministic tests cover authentication, session cookies, session renewal, route variants and directions, empty and malformed observations, refusal and transient errors, cancellation and stale-data expiry. Live arrival predictions are not implemented.

The supplied token matches the developer-portal value, but the desktop authentication check returned JSON `false`. Successful authenticated access, real vehicle coverage, service quotas and on-device operation remain to be verified. Registration instructions do not document another activation step. See [validation.md](validation.md) for reproducible checks and device-test requirements.
