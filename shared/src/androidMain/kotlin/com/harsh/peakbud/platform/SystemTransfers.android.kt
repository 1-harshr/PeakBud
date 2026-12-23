package com.harsh.peakbud.platform

/** Android keeps the app's own transfers going in the background with a foreground service (DownloadService). */
actual fun systemTransfers(): SystemTransfers? = null
