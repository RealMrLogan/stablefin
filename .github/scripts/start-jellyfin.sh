#!/usr/bin/env bash
# Starts an empty Jellyfin server with the user "check" and the password "check". Usage: start-jellyfin.sh [<port>]
set -euo pipefail

server="http://localhost:${1:-8096}"
docker run --detach --name "stablefin-check-${1:-8096}" --publish "${1:-8096}:8096" jellyfin/jellyfin:12.4 > /dev/null

ask() {
  curl --silent --show-error --fail --retry 60 --retry-delay 2 --retry-all-errors --output /dev/null "$server/$1" "${@:2}"
}

post() {
  ask "$1" --header "Content-Type: application/json" --data "$2"
}

ask Startup/Configuration
post Startup/Configuration '{"ServerName":"Check","UICulture":"en-US","MetadataCountryCode":"US","PreferredMetadataLanguage":"en"}'
# The server makes its first user when asked for it.
ask Startup/User
post Startup/User '{"Name":"check","Password":"check"}'
post Startup/RemoteAccess '{"EnableRemoteAccess":true,"EnableAutomaticPortMapping":false}'
ask Startup/Complete --request POST
echo "Jellyfin is ready."
