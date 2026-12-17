# syntax=docker/dockerfile:1
FROM python:3.14-alpine
ARG VERSION=dev
LABEL org.opencontainers.image.title="transitflow-payment-simulator" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.source="https://github.com/GFaria0101/transitflow"
WORKDIR /app
COPY simulator.py .
RUN adduser -D -H simulator
USER simulator
EXPOSE 8090
HEALTHCHECK --interval=5s --timeout=3s --retries=10 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8090/health', timeout=2)"
CMD ["python", "-u", "simulator.py"]
