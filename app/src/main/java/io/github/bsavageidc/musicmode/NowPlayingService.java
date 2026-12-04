package io.github.bsavageidc.musicmode;

import android.service.notification.NotificationListenerService;

/**
 * Turning on "notification access" for Music Mode is how Android lets an app see what other apps
 * (Spotify, YouTube, ...) are playing and control them. Music Mode doesn't read or store notifications.
 */
public class NowPlayingService extends NotificationListenerService { }
