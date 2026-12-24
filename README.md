# Nothing VPN

Минимальный VPN для Android в стиле Nothing Phone.

## Что это

- Android-приложение на Kotlin + Jetpack Compose.
- Использует системный `VpnService` (Android SDK) для перехвата DNS-запросов.
- Два режима:
  - **DNS** — перехват DNS-запросов и перенаправление на `dns.comss.one` (`109.73.193.146`).
  - **BYE DPI** — полный туннель через локальный ByeDPI + hev-socks5-tunnel с стратегией обхода DPI для YouTube и зарубежных сайтов (без удалённого сервера).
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

## Стратегия ByeDPI

```
-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s18+s -d21+s -s24+s -d27+s -s30+s -d33+s -s36+s -r1+s -f-1 -t5 -a5 -At -d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s18+s -d21+s -s24+s -d27+s -s30+s -r1+s -f-1 -S -t3 -a5
```

Локальный SOCKS5-прокси `ciadpi` (`127.0.0.1:1080`) поднимается нативным `libbyedpi.so`, трафик из TUN переводит на него `libhev-socks5-tunnel.so`. Обе библиотеки (arm64-v8a, armeabi-v7a, x86, x86_64) взяты из релиза ByeByeDPI v1.8.3; лицензии в `app/src/main/assets/native_licenses.txt`.

VPN-сервис и нативные движки изолированы в отдельном процессе `:native`, поэтому сбой нативной библиотеки не роняет интерфейс приложения; состояние передаётся в UI через broadcast и heartbeat.

DNS-сервер задан только одним именем `dns.comss.one`: при подключении приложение получает его актуальные A-записи и выбирает IP, который действительно отвечает на DNS-запросы (старый адрес `109.73.193.146` больше не обслуживает DNS).
