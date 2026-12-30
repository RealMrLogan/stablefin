#!/usr/bin/env bash
# Starts a Jellyfin server with one movie, "Test Pattern", and the user "check" with the password "check".
# Usage: start-jellyfin.sh [<port>]
set -euo pipefail

server="http://localhost:${1:-8096}"
name="stablefin-check-${1:-8096}"
docker run --detach --name "$name" --publish "${1:-8096}:8096" jellyfin/jellyfin:12.4 > /dev/null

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

# Two minutes, so that there is time to watch some of it and leave before the end.
docker exec "$name" sh -c 'mkdir -p "/media/Test Pattern (2026)" && /usr/lib/jellyfin-ffmpeg/ffmpeg -v error \
  -f lavfi -i testsrc2=size=1280x720:rate=24:duration=120 -f lavfi -i sine=duration=120 \
  -c:v libx264 -preset ultrafast -b:v 1M -pix_fmt yuv420p -c:a aac "/media/Test Pattern (2026)/Test Pattern (2026).mkv"'

client='MediaBrowser Client="check", Device="check", DeviceId="check", Version="1"'
token=$(curl --silent --show-error --fail "$server/Users/AuthenticateByName" --header "Authorization: $client" \
  --header "Content-Type: application/json" --data '{"Username":"check","Pw":"check"}' | jq --raw-output .AccessToken)
signed_in="Authorization: $client, Token=\"$token\""
# No internet providers, so the check depends on nothing outside this machine.
ask "Library/VirtualFolders?name=Movies&collectionType=movies&refreshLibrary=true" --header "$signed_in" \
  --header "Content-Type: application/json" \
  --data '{"LibraryOptions":{"PathInfos":[{"Path":"/media"}],"TypeOptions":[{"Type":"Movie","MetadataFetchers":[],"ImageFetchers":[]}]}}'
for _ in $(seq 60); do
  # The length is known once the server has looked into the file.
  if curl --silent --fail "$server/Items?recursive=true&includeItemTypes=Movie" --header "$signed_in" |
    jq --exit-status '.Items[0].RunTimeTicks > 0' > /dev/null; then
    echo "Jellyfin is ready."
    exit 0
  fi
  sleep 2
done
echo "::error::Jellyfin did not find the movie."
exit 1
