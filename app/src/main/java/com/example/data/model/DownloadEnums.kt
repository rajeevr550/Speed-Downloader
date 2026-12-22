package com.example.data.model

enum class DownloadType {
    HTTP,
    MAGNET,
    TORRENT_FILE
}

enum class DownloadStatus {
    QUEUED,
    PROBING,
    DOWNLOADING,
    MERGING,
    SEEDING,
    PAUSED,
    COMPLETED,
    ERROR
}

enum class FileCategory(val label: String) {
    VIDEO("Video"),
    AUDIO("Audio"),
    DOCUMENT("Docs"),
    ARCHIVE("Archive"),
    APP("Apps"),
    IMAGE("Images"),
    TORRENT("Torrent"),
    OTHER("Other")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

enum class DownloadFilter(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    TORRENTS("Torrents"),
    QUEUED("Queued"),
    PAUSED("Paused"),
    ERRORS("Errors")
}

enum class AppTab(val label: String) {
    DOWNLOADS("Downloads"),
    BROWSER("Browser"),
    COMPLETED("Completed"),
    SETTINGS("Settings")
}
