FROM python:3.12-slim

RUN apt-get update && apt-get install -y --no-install-recommends git ripgrep curl && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY . .

ENV ENVO_HOST=0.0.0.0
ENV ENVO_PORT=8765
EXPOSE 8765

CMD ["uvicorn", "envo.server:app", "--host", "0.0.0.0", "--port", "8765"]
