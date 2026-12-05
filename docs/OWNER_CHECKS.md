# Что проверить руками и как это сделать

Всё, что можно было проверить с хоста и с устройства, уже проверено и записано в
[VERIFICATION](VERIFICATION.md). Ниже — только оставшееся, по одной странице на проверку,
с готовыми командами и ожидаемым результатом. Проверки ставятся в таком порядке: сначала
состояние устройства, потом быстрый смоук, потом то, что я проверить не смог.

## 0. Подготовка

```sh
cd /home/astra/Проекты/Android/AppGuard

# Модуль. Любая из двух сборок: preview ставится как io.github.imkamaran.appguard.preview
adb install -r /home/astra/Проекты/Android/appguard-artifacts/AppGuard-Preview-system-denial.apk
# Пробные приложения (target и control) — нужны для проверок контактов и локации
adb install -r /home/astra/Проекты/Android/appguard-artifacts/testapp-target-debug.apk
adb install -r /home/astra/Проекты/Android/appguard-artifacts/testapp-control-debug.apk
```

Скрипты в `tools/verify` знают `ADB` (по умолчанию `adb`), `PKG` (applicationId модуля) и
`USER_ID` (по умолчанию 0). Дальше везде:

```sh
export PKG=io.github.imkamaran.appguard.preview
```

Три скрипта, которые делают проверку за вас:

- `sh tools/verify/denial-status.sh <пакет>` — только читает: права, общий UID, политика из
  конфига, запись журнала отказа. Ничего не меняет.
- `sh tools/verify/contacts-check.sh <target> [control]` — сам ставит Allow, потом Restrict,
  прогоняет пробу всеми пятью формами запроса, печатает оба результата и **возвращает конфиг
  как был**. Требует, чтобы у пробных приложений были выданы `READ_CONTACTS`,
  `READ_CALL_LOG`, `READ_CALENDAR` (скрипт сам скажет: `adb shell pm grant …`).
- `sh tools/verify/verdict-check.sh <конфиг> <target> <control> <проба>:<ожидание target>:<ожидание control> …`
  — ставит конфиг один раз, гоняет пробы в обоих приложениях, печатает `verdict.<проба>=PASS|FAIL`
  и возвращает конфиг. Суффикс `@remote` запускает ту же проверку во втором процессе приложения.
  Ждёт публикацию конфига, поэтому показывает именно тот режим, который вы поставили, а не
  предыдущий. Пример:

  ```sh
  ALLOW_GLOBAL=1 PKG=io.github.imkamaran.appguard.preview tools/verify/verdict-check.sh \
      tools/verify/config_contacts_restrict.json io.github.imkamaran.agprobe io.github.imkamaran.agprobe.control \
      contacts:restrict:allow contacts@remote:restrict:allow calllog:restrict:allow calendar:restrict:allow
  ```

  Для Simulate передайте ожидаемое значение: `MARKER=48.8584,2.2945 … last:simulate:allow`.

Проверить, что модуль вообще работает после перезагрузки:

```sh
adb shell pm grant io.github.imkamaran.agprobe android.permission.ACCESS_FINE_LOCATION   # если нужно
adb logcat -c; adb shell am start -n io.github.imkamaran.agprobe/io.github.imkamaran.agprobe.ProbeActivity --es probe last; sleep 5
adb logcat -d -s AGProbe:I
```

Если в `adb logcat -s AGProbe:I` ошибка `SecurityException` про разрешение — это не поломка,
а выданное/невыданное право. Если же на странице приложения в модуле нет строки «Хуки
установлены», модуль не инжектится. Причина на этом телефоне уже известна и лечится так:

```sh
# 1. Кто инжектит: OriginZygisk (движок ReZygisk внутри OriginSU), а не сам Vector
adb shell su -c '/data/adb/ksu/originzygisk/bin/originzygiskctl bootguard status'
#    latched=yes -> движок выключил себя после трёх загрузок без подтверждения готовности
adb shell su -c '/data/adb/ksu/originzygisk/bin/originzygiskctl bootguard reset'
# 2. Перезагрузка и проверка
adb reboot && sleep 60
adb shell su -c 'cat /data/adb/rezygisk/state.json'   # "zygote": {"64": 1}
```

Надёжное подтверждение готовности: скрипт `/data/adb/boot-completed.d/zz-originzygisk-confirm.sh`
(создан 04.12.2026). Проверка внутри `launch.sh` работает из post-fs-data, где
`sys.boot_completed` ещё не выставлен, поэтому каждая загрузка считалась неудачной и после трёх
движок выключал себя. Скрипт запускается после завершения загрузки, ждёт инжект зиготы и пишет
`confirmed` + сбрасывает `failures`. Проверено: `bootguard status` → `state=confirmed`,
`failures=0`. Если файл пропал при обновлении OriginSU — создайте его заново или делайте
`bootguard reset` после каждой загрузки.

Три загрузки подряд 04.12.2026 посчитались неудачными из-за ошибки в проверке готовности:
`launch.sh` искал `"state": "0"`, а движок пишет `"state": 0` без кавычек. После патча
(`grep -Eq '"state": *"?0"?'`, резервная копия рядом — `launch.sh.bak-appguard`) счётчик
сбрасывается сам. Если патч потерялся при обновлении OriginSU — повторите его или просто
делайте `bootguard reset` после каждой перезагрузки, пока не появится «готов».

Если причина другая (модуль выключен, приложения нет в области видимости), это видно в
менеджере Vector; после исправления перезагрузите телефон — область видимости применяется к
новым процессам.

## 1. Смоук (2 минуты)

1. Открыть модуль: сверху должно быть «Защита работает», на главной — список приложений.
2. Открыть любое приложение с политикой: должны быть строки «Хуки установлены …».
3. `sh tools/verify/denial-status.sh io.github.imkamaran.agprobe` — печатает права, UID,
   политику и запись журнала. Это ваша точка отсчёта для всех проверок ниже.

## 2. Глобальный выключатель при уже отозванных правах

Что проверяем: откат системного отказа не делается молча, а остаётся видимым и отменяемым.

1. Приложение `AppGuard Probe` → «Ограничить» у местоположения → включить «Запретить
   местоположение и в Android» → Применить.
2. `sh tools/verify/denial-status.sh io.github.imkamaran.agprobe` → `state=APPLIED`,
   оба права `granted=false`.
3. Home → выключить «Применять политики» (глобальный тумблер).
4. Снова открыть страницу `AppGuard Probe`, раздел «Местоположение».

Ожидается: строка «Системный отказ применён…» на месте, кнопка «Вернуть разрешения» работает,
а права остаются отозванными, пока вы их не вернёте. Никакого автоматического возврата при
выключении тумблера быть не должно.

Откат: включить тумблер обратно, нажать «Вернуть разрешения».

## 3. Право изменено руками после отказа

Два разных случая, оба уже проверены на устройстве — повторите, если хотите убедиться:

**A. Одно из двух разрешений выдали обратно вручную.** Возврат досылает второе и ни о чём не
спрашивает — решение пользователя не отменяется:
```sh
adb shell pm grant io.github.imkamaran.agprobe android.permission.ACCESS_FINE_LOCATION
```
Затем «Вернуть разрешения» → журнал `RESTORED`, COARSE выдано, FINE не тронуто.

**B. Право «зафиксировано» пользователем, либо установка изменилась.** Тогда возврат
отказывается и ничего не выдаёт:
```sh
adb shell pm set-permission-flags io.github.imkamaran.agprobe android.permission.ACCESS_COARSE_LOCATION user-fixed
```
Ожидается: «Конфликт…», журнал `CONFLICT` с причиной `COARSE_LOCATION was fixed by the user or
the device policy`; снять флаг: `adb shell pm clear-permission-flags … user-fixed`.

**Дрейф.** Если право выдали в настройках Android, пока экран модуля был в фоне, при возврате на
экран появляется строка «Дрейф: … снова выдано, изменено вне AppGuard» — запись ниже не
совпадает с реальностью. Это и есть проверка, что статус не врёт.

## 4. Приложение удалено, когда запись говорит «применено»

1. Применить отказ для `AppGuard Probe` (шаг 2.1) и **не закрывая редактор** удалить приложение:
   `adb uninstall io.github.imkamaran.agprobe`
2. Нажать «Вернуть разрешения».

Ожидается: «Конфликт…», журнал `CONFLICT` с причиной `the app is no longer installed; reinstall it
first`, ничего не выдаётся. После установки приложения заново запись остаётся, но политики уже
нет — её убирает сам модуль при запуске.

Записи журнала видны в Settings → «Отозванные права Android»: там же кнопка «Вернуть разрешения».
Раздел работает и тогда, когда политика уже удалена или глобальный выключатель выключен — раньше
в этом состоянии запись было нигде не найти. Проверено так: отказ применён из редактора, политика
удалена скриптом, в Settings запись на месте, возврат прав оттуда сработал (`granted=true`,
строка «Ничего не отозвано»).

## 5. Настоящее приложение с Play services — главное обещание

Это проверка того самого P0: Restrict на `LocationManager` **не** скрывает местоположение от
`FusedLocationProviderClient`, а системный отказ — скрывает.

Нужно любое приложение с картой, использующее Play services (Google Maps, Яндекс.Карты, 2ГИС,
Organic Maps) — на этом устройстве сейчас их нет, поставьте вручную.

1. Добавить приложение в область видимости модуля (Apps → приложение → политика).
2. Location → «Ограничить», «Запретить местоположение и в Android» **выключено**.
3. Открыть карту, нажать «моё местоположение».

Ожидается: точка остаётся реальной (или карта её показывает) — это задокументированный предел,
а не баг.
4. Включить «Запретить местоположение и в Android» → Применить, перезапустить карту.

Ожидается: приложение теряет разрешение и просит его снова, «моё местоположение» не работает;
в `denial-status` — `state=APPLIED`.

Откат: «Вернуть разрешения», снять политику, убрать приложение из области видимости модуля.

## 6. Настоящее приложение с контактами

Проверяем, что пустой курсор не ломает чужой код.

- Быстро, но системное приложение: `com.google.android.contacts` (Google Контакты). Добавить в
  область видимости, политика Contacts → Restrict, открыть: список контактов пуст, приложение не
  падает. Это Google-приложение; если не хотите его хукать — используйте вариант ниже.
- Третьестороннее: любой мессенджер или клиент соцсети, который читает контакты (VK, Telegram,
  WhatsApp). Политика Contacts → Restrict, открыть список друзей/контактов: контакты исчезают,
  приложение работает.

Ожидается: `rows=0` в пробе и пустой список в приложении; control-приложение (без политики)
читает как обычно. Откат: убрать политику и из области видимости.

## 7. Release-сборка

Debug и preview я проверял, release — нет.

```sh
./gradlew :app:assembleRelease        # без keystore.properties подписывается debug-ключом
adb install -r app/build/outputs/apk/release/app-release.apk
```

Release ставится как отдельный пакет (`io.github.imkamaran.appguard`), поэтому в менеджере Vector
его нужно включить отдельно и **выдать ему root в KernelSU** — иначе системный отказ не сработает
(именно на этом я споткнулся: у debug-сборки не было root, и `su` из неё не выполнялся).
Проверить: политика на пробном приложении → контакты `rows=0`; отказ → `SecurityException`.

## 8. Политика из прежней версии

Это уже произошло: ваши политики были записаны старой версией, новая их прочитала и сохранила с
`systemDenial: false`, и ни одной операции отказа не выполнялось. Подтвердить:

```sh
sh tools/verify/denial-status.sh <любой ваш пакет с политикой>
```

Ожидается: `denial journal: (no record)`, `location.systemDenial=false`. Если хотите повторить
по-настоящему: поставьте обратно старый APK (`appguard-artifacts/AppGuard-Preview.apk`), задайте
политику, затем поставьте новый и повторите команду.

## 9. Общий UID

На этом устройстве не проверяется: общий UID только у системных провайдеров
(`com.android.providers.contacts`, `…media`, `…downloads` и соседи), а их нет в списке приложений
модуля, и заводить им политику не следует. Код отказывает до любых действий; чтобы проверить это
на устройстве, нужна любая пара пользовательских приложений с общим UID. Если хотите — сделаю
в модуле показ всех пакетов (включая провайдеров) только для чтения статуса, без политик.

## 10. Откат всего за один шаг

```sh
# политики: снять тестовые в редакторе (корзина) — удаление само вернёт отозванные права
# или восстановить сохранённую копию конфига:
PKG=io.github.imkamaran.appguard.preview sh tools/verify/restorecfg.sh <файл-бэкапа>

# права, выданные вручную для проверок:
adb shell pm revoke io.github.imkamaran.agprobe android.permission.READ_CONTACTS   # и остальные
adb shell pm grant  io.github.imkamaran.agprobe android.permission.ACCESS_FINE_LOCATION
```

## Если что-то не так — что прислать

```sh
sh tools/verify/denial-status.sh <пакет>
adb logcat -d -s AGProbe:I | tail -40
adb shell "su -c 'tail -40 /data/adb/lspd/log/verbose_\$(ls -1t /data/adb/lspd/log/ | grep verbose | head -1 | sed s/verbose_//)'"
adb shell "su -c 'cat /data/data/io.github.imkamaran.appguard.preview/files/system-denial.json'"
```

Этого достаточно, чтобы понять, что именно не сработало: хук не встал, право не выдано,
отзыв не прошёл или журнал не тот.
