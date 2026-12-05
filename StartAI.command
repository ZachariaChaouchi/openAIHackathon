#!/bin/zsh
set -e
cd -- "${0:A:h}"

if [[ -z "$OPENAI_API_KEY" ]]; then
    IFS= read -rs 'OPENAI_API_KEY?Paste your OpenAI API key, then press Return: ' </dev/tty
    print
fi
OPENAI_API_KEY=${OPENAI_API_KEY//[[:space:]]/}
if [[ -z "$OPENAI_API_KEY" ]]; then
    print -u2 'No API key was entered.'
    exit 1
fi

export OPENAI_API_KEY
export PORT=${PORT:-8084}
export DATA_DIR=${DATA_DIR:-plate-data}
exec java -jar PlateNotes.jar
