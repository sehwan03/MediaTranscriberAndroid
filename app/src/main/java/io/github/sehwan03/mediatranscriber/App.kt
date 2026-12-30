package io.github.sehwan03.mediatranscriber

import android.app.Application

class App : Application() {
    /** 화면을 닫았다 열어도 작업이 이어지도록 앱 전체에서 하나만 쓴다 */
    val controller by lazy { Controller(this) }
}
