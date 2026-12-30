# Лицензии сторонних компонентов

Для версии 0.1.0 проверены граф `releaseRuntimeClasspath`, лицензии в метаданных выбранных версий Maven и уведомления, доступные в собранном APK.

| Компоненты | Лицензия |
| --- | --- |
| AndroidX, включая Compose, Material 3, Room, Lifecycle и DataStore | [Apache-2.0](licenses/Apache-2.0.txt) |
| Kotlin, Kotlin Coroutines, Kotlinx Serialization и аннотации JetBrains | [Apache-2.0](licenses/Apache-2.0.txt) |
| Retrofit, OkHttp, Okio, Coil, Guava ListenableFuture | [Apache-2.0](licenses/Apache-2.0.txt) |
| Внешний Protobuf в AndroidX DataStore | [BSD-3-Clause](licenses/Protobuf-BSD-3-Clause.txt). [Исходная лицензия Protocol Buffers](https://github.com/protocolbuffers/protobuf/blob/v3.25.5/LICENSE). |
| Public Suffix List в OkHttp | [MPL-2.0](licenses/MPL-2.0.txt). [Исходные данные списка](https://publicsuffix.org/list/). |

Лицензии Apache-2.0 и BSD-3-Clause совместимы с GPL версии 3 при сохранении уведомлений. Данные Public Suffix List остаются под MPL-2.0. В APK сохраняется уведомление OkHttp со ссылкой на исходные данные. Оригинальные уведомления, включённые библиотеками в APK, сохраняются при сборке. Исходный код SaleScope доступен в том же репозитории, что и выпуски приложения. Для проверки графа после обновления зависимостей выполните `./gradlew :app:dependencies --configuration releaseRuntimeClasspath` из каталога `android`.

[Справочник GNU по GPLv3](https://www.gnu.org/licenses/quick-guide-gplv3.html)
