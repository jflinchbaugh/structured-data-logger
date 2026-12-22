#!/bin/sh
set -e

cd /app

exec java \
    --add-opens=java.base/java.nio=ALL-UNNAMED \
    --enable-native-access=ALL-UNNAMED \
    -server -Xms256m -Xmx256m \
    -jar /app/app.jar "$@"
