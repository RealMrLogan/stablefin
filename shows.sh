#!/bin/bash
# adds 24 shows; the first has 14 episodes
set -e
s=http://localhost:8096; n=stablefin-check-8096
docker exec $n sh -c 'F="/media/Test Pattern/Test Pattern.mkv"
for i in $(seq -w 1 24); do d="/shows/Show $i/Season 01"; mkdir -p "$d"; k=2; [ $i = 01 ] && k=14
for e in $(seq -w 1 $k); do cp "$F" "$d/Show $i S01E$e.mkv"; done; done
/usr/lib/jellyfin-ffmpeg/ffmpeg -v error -y -stream_loop 119 -i "$F" -c copy "/shows/Show 01/Season 01/Show 01 S01E02.mkv"; ls -la "/shows/Show 01/Season 01" | head -5'
c='MediaBrowser Client="check", Device="check", DeviceId="check", Version="1"'
t=$(curl -sf $s/Users/AuthenticateByName -H "Authorization: $c" -H 'Content-Type: application/json' -d '{"Username":"check","Pw":"check"}' | jq -r .AccessToken)
a="Authorization: $c, Token=\"$t\""
curl -sf -X POST "$s/Library/VirtualFolders?name=Shows&collectionType=tvshows&refreshLibrary=true" -H "$a" -H 'Content-Type: application/json' -d '{"LibraryOptions":{"PathInfos":[{"Path":"/shows"}],"TypeOptions":[{"Type":"Series","MetadataFetchers":[],"ImageFetchers":[]},{"Type":"Season","MetadataFetchers":[],"ImageFetchers":[]},{"Type":"Episode","MetadataFetchers":[],"ImageFetchers":[]}]}}'
for _ in $(seq 60); do k=$(curl -sf "$s/Items?recursive=true&includeItemTypes=Episode&limit=0" -H "$a" | jq .TotalRecordCount); echo "episodes $k"; [ "$k" -ge 60 ] && break; sleep 3; done
sleep 5
