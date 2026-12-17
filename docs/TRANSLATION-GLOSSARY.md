# Translation glossary

PureTV ships in English, Spanish (`es`), Brazilian Portuguese (`pt-BR`), German
(`de`), French (`fr`) and Italian (`it`). All three apps read one catalogue in
`core/src/commonMain/kotlin/com/puretv/twitch/core/i18n/`:

- `Str.kt` holds every key with its English text. Add new keys here.
- `lang/<Language>.kt` maps the same key names to that language, one
  `Key = text` per line, split into sections (`CORE`, `APP1`, `APP2`, `PHONE`,
  `TV`) only to keep each string constant small.
- `CatalogueTest` fails if a language is missing a key, keeps a key that no
  longer exists, drops or renames a `{placeholder}`, or gets a plural wrong.

## Writing a translation

- Placeholders are `{name}`. Keep every one, spelled the same; move them wherever
  the sentence reads best.
- Plurals have two forms separated by `|`: `one | other`. Both must contain
  `{count}`. French and Brazilian Portuguese use the "one" form for 0 as well
  (CLDR), so never hard-code "1".
- `\n` is a line break. A value cannot contain `$` or three double quotes.
- Match the English length where you can: buttons, chips, pills and the desktop
  rail are single lines. When a phrase has to be long, prefer a shorter word over
  an abbreviation nobody uses.
- Keep the tone of the English: plain, friendly, no exclamation marks, no
  marketing. Say what happened and what to do.
- Address the viewer as each language's streaming apps do: `tú` (es), `você`
  (pt-BR), `du` (de), `vous` (fr), `tu` (it).

## Never translate

- Brand and product names: PureTV, PureTV for Twitch, Twitch, 7TV, BTTV /
  BetterTTV, FFZ / FrankerFaceZ, NVIDIA, RTX Video, Super Resolution, HDR, VLC,
  mpv, Turbo, Prime, Fire TV app names.
- Channel names, stream titles, categories, chat messages and anything else that
  comes from Twitch.
- Keyboard key and remote button names: Space, Esc, Ctrl, Cmd, Shift, Up / Down,
  Left / Right, Page Up / Page Down, F11, OK, BACK. Translate the words around
  them ("Space play or pause" becomes "Space reproducir o pausar").
- Chat commands and their colour names (`/ban`, `/color blue`); only the
  argument names in angle brackets are translated.
- The chat rank chips HOST, MOD and SUB, which read the same in every language's
  Twitch community.
- URLs and addresses such as twitch.tv/activate and recent-messages.robotty.de.
- Log lines, diagnostics, timing events and the debug-only "Simulate ads" switch.

Windows, Android and Fire TV settings paths (Settings > System > Display) are
written the way each system names them in that language.

## Key terms

| English | es | pt-BR | de | fr | it |
|---|---|---|---|---|---|
| stream (a live broadcast) | directo | live / transmissão | Stream | stream | live |
| live (state) | en directo | ao vivo | live | en direct | in live |
| go live | empezar un directo | entrar ao vivo | live gehen | passer en live | andare in live |
| past broadcast / VOD | emisión anterior | transmissão anterior | vergangene Übertragung | ancienne diffusion | trasmissione passata |
| video | vídeo | vídeo | Video | vidéo | video |
| clip | clip | clipe | Clip | clip | clip |
| highlight | destacado | destaque | Highlight | temps fort | highlight |
| chat | chat | chat | Chat | chat | chat |
| emote | emote | emote | Emote | emote (f.) | emote (f.) |
| badge | insignia | insígnia | Abzeichen | badge | badge |
| channel | canal | canal | Kanal | chaîne | canale |
| category | categoría | categoria | Kategorie | catégorie | categoria |
| viewers | espectadores | espectadores | Zuschauer | spectateurs | spettatori |
| follow / following (tab) | seguir / Siguiendo | seguir / Seguindo | folgen / Gefolgt | suivre / Suivis | seguire / Seguiti |
| unfollow | dejar de seguir | deixar de seguir | entfolgen | ne plus suivre | smettere di seguire |
| subscriber | suscriptor | inscrito | Abonnent | abonné | abbonato |
| moderator | moderador | moderador | Moderator | modérateur | moderatore |
| whisper | susurro | sussurro | Flüsternachricht | chuchotement | sussurro |
| timeout (chat) | expulsión temporal | castigo | Timeout | exclusion | timeout |
| ban | banear | banir | bannen | bannir | bannare |
| go-live alert | aviso de directo | alerta de live | Live-Benachrichtigung | alerte de live | avviso live |
| multi-stream | multidirecto | multilive | Multistream | multistream | multi-live |
| mini player | minirreproductor | miniplayer | Mini-Player | mini-lecteur | mini player |
| theater mode | modo cine | modo cinema | Kinomodus | mode cinéma | modalità cinema |
| sign in / sign out | iniciar / cerrar sesión | entrar / sair | anmelden / abmelden | se connecter / se déconnecter | accedi / esci |
| ad blocking | bloqueo de anuncios | bloqueio de anúncios | Werbeblocker | blocage des pubs | blocco pubblicità |
| sleep timer | temporizador | timer para desligar | Sleep-Timer | minuteur de mise en veille | timer di spegnimento |
| tray (desktop) | bandeja del sistema | bandeja do sistema | Infobereich | zone de notification | area di notifica |

## Formatting

Numbers, compact counts and dates come from `LocaleFormat`, not from the
catalogue: "12.3K" becomes "12,3 mil" (es, pt-BR), "12,3 Tsd." (de), "12,3 k"
(fr) and "12,3K" (it) through the `CompactThousands` / `CompactMillions` keys
and the language's decimal mark. French thousands separators use a no-break
space so a number never wraps.

## Adding a language

1. Add an entry to `AppLanguage` (tag, native name) and its plural rule in
   `AppLanguage.isOne`, and map its primary subtag in `AppLanguage.resolve`.
2. Copy `lang/Italian.kt`, translate every line, and add it to `Catalogues`.
3. Run `./gradlew :core:desktopTest`; `CatalogueTest` lists anything missing.
