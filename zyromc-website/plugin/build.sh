#!/usr/bin/env bash
# Builds ZYRODelivery without Maven. Needs a JDK (8 or newer) and the Spigot API jar.
#
#   ./build.sh /path/to/spigot-api-1.16.5-R0.1-SNAPSHOT.jar
#
# Get the API jar from:
#   https://hub.spigotmc.org/nexus/content/repositories/snapshots/org/spigotmc/spigot-api/
# (or just run: mvn clean package)
set -e
API="${1:?usage: ./build.sh <spigot-api.jar>}"
rm -rf build && mkdir -p build/classes
javac -encoding UTF-8 -source 1.8 -target 1.8 -cp "$API" -d build/classes $(find src/main/java -name '*.java')
cp src/main/resources/plugin.yml src/main/resources/config.yml build/classes/
(cd build/classes && jar cf ../ZYRODelivery-1.0.0.jar .)
echo "built build/ZYRODelivery-1.0.0.jar"
