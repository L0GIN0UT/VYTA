# VYTA transactional emails

Files: `code.html` / `code.txt` (one-time code), `account_exists.html` / `account_exists.txt` (registration attempt for an already registered address, no code).
Send both parts as multipart/alternative. Inline styles only, no images, no tracking.

## Subjects
| Purpose | Subject |
|---|---|
| register, reset, change | Код подтверждения VYTA |
| account_exists | У вас уже есть аккаунт VYTA |

## code.* placeholders
| Placeholder | Value |
|---|---|
| `{{code}}` | 6 digits |
| `{{purpose_title}}` | register: Подтвердите почту; reset: Восстановление пароля; change: Смена пароля |
| `{{purpose_text}}` | see the boards F5_EmailCode / F5_EmailCodeReset / F5_EmailCodeChange |
| `{{ttl_text}}` | server-pluralized, e.g. `15 минут` |
| `{{ignore_text}}` | register, reset: `Если это были не вы — просто проигнорируйте письмо. Ничего не изменится.`; change: `Если пароль меняли не вы, значит кто-то знает ваш пароль. Откройте VYTA и восстановите пароль через «Забыли пароль?».` |

`account_exists.*` has no placeholders. Do not reveal on screen that the address is registered: the app proceeds to the code step as usual and only this email tells the owner.
