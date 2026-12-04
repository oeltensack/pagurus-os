FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt requirements-vision.txt ./
RUN pip install --no-cache-dir -r requirements.txt
# Erkennung (Gesichter/QR/Kennzeichen) – abschaltbar mit  VISION=0  in der .env (kleineres Image)
ARG VISION=1
RUN if [ "$VISION" = "1" ]; then pip install --no-cache-dir -r requirements-vision.txt; fi
COPY *.py version.json ./
COPY static ./static
ENV DATA_DIR=/data PYTHONUNBUFFERED=1
EXPOSE 8080
CMD ["uvicorn", "pagurus_cloud:app", "--host", "0.0.0.0", "--port", "8080", "--proxy-headers"]
