FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app

COPY requirements.txt .
# Patch installer/build tools before installing application dependencies.
RUN python -m pip install --no-cache-dir --upgrade \
        pip==26.3.1 setuptools==84.1.0 wheel==0.46.3 packaging==26.4 \
    && python -m pip install --no-cache-dir -r requirements.txt \
    && python -m pip check

# Copy application code and UI assets explicitly. Runtime data and local
# configuration must remain outside the image.
COPY *.py ./
COPY templates/index.html templates/
COPY static/admin.js static/admin.css static/
RUN mkdir -p /app/static/logos /data

# TrueNAS Scale Custom App usually allows mapping internal port to external port. We'll use 30060.
EXPOSE 30060

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "30060", "--limit-concurrency", "48", "--timeout-keep-alive", "5"]
