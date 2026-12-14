#!/bin/sh
set -e

cd /app

if [ "$#" -gt 0 ]; then
    exec java \
        --add-opens=java.base/java.nio=ALL-UNNAMED \
        --enable-native-access=ALL-UNNAMED \
        -server -Xms64m -Xmx256m \
        -jar /app/app.jar "$@"
fi

exec java \
    --add-opens=java.base/java.nio=ALL-UNNAMED \
    --enable-native-access=ALL-UNNAMED \
    -server -Xms64m -Xmx64m \
    -jar /app/app.jar "${port:-6000}" ${DATAHIKE_PATH:+"${DATAHIKE_PATH}"}
