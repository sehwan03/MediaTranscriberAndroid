plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 내장 Kotlin 을 Compose 컴파일러와 같은 버전으로 맞춘다
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
