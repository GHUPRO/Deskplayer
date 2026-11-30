package org.example.deskplayer

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform