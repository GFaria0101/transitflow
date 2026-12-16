FROM python:3.14-alpine
WORKDIR /app
COPY simulator.py .
RUN adduser -D -H simulator
USER simulator
EXPOSE 8090
HEALTHCHECK --interval=5s --timeout=3s --retries=10 \
  CMD python -c "import urllib.request; urllib.request.urlopen('http://localhost:8090/health', timeout=2)"
CMD ["python", "-u", "simulator.py"]
