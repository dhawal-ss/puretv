#!/bin/sh
# Starts PureTV inside the Flatpak sandbox. The app image is the one jpackage made
# (it carries its own Java runtime), installed under /app/lib/puretv.
#
# libVLC is the one built into this Flatpak: its plugins are found through VLC_PLUGIN_PATH.
# Data lives under XDG_CONFIG_HOME and XDG_CACHE_HOME, which Flatpak points inside
# ~/.var/app/io.github.dhawal_ss.PureTV, so the single-instance lock and the activation
# folder PureTV keeps there are shared by every copy started from the same Flatpak.
export VLC_PLUGIN_PATH=/app/lib/vlc/plugins
exec /app/lib/puretv/bin/"PureTV for Twitch" "$@"
