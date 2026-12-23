# Nothing VPN

Минимальный VPN для Android в стиле Nothing Phone.

## Что это

- Android-приложение на Kotlin + Jetpack Compose.
- Использует системный `VpnService` (Android SDK) для перехвата DNS-запросов.
- DNS-запросы локально перенаправляются на выбранный провайдер (Cloudflare / Google / Quad9 / AdGuard).
- Интерфейс в эстетике Nothing: чёрный фон, моноширинная типографика, точечные элементы, красный акцент.

## Как работает

Приложение поднимает локальный VPN-интерфейс (`10.0.0.2/24`) и назначает DNS `10.0.0.1`. 
Только DNS-трафик маршрутизируется в туннель; сервис читает DNS-пакеты из TUN, пересылает запросы на выбранный upstream DNS и возвращает ответ обратно в интерфейс. 
Остальной трафик идёт напрямую, поэтому интернет не ломается даже без удалённого VPN-сервера.

## Сборка

Нужны Android SDK (platform 34, build-tools 34.0.0) и JDK 17.

```bash
./gradlew assembleDebug
```

Или через установленный gradle:

```bash
gradle assembleDebug
```

Готовый APK будет в `app/build/outputs/apk/debug/`.

## Структура

- `app/src/main/java/com/nothingvpn/app/NothingVpnService.kt` — VPN-сервис (VpnService, туннель, DNS-forwarding).
- `app/src/main/java/com/nothingvpn/app/MainActivity.kt` — UI (Compose, Nothing-стиль).
- `app/src/main/java/com/nothingvpn/app/ui/Theme.kt` — тема/цвета.
- `app/src/main/java/com/nothingvpn/app/DnsProvider.kt` — список DNS-провайдеров.

## Шрифт

Используется **Nothing Font 1** авторства Dmitriy Sychiov (sychoff) с FontStruct:
https://fontstruct.com/fontstructions/show/2146737

Лицензия: SIL Open Font License 1.1. Файлы `license.txt` и `readme.txt` включены в `app/src/main/assets/`.
