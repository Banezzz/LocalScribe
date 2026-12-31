FROM debian:bookworm-slim AS build
RUN apt-get update && apt-get install -y --no-install-recommends \
    build-essential ca-certificates cmake git && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY CMakeLists.txt .
COPY core/ core/
RUN cmake -S . -B build -DCMAKE_BUILD_TYPE=Release -DGGML_NATIVE=OFF \
    -DBUILD_TESTING=OFF && cmake --build build --target localscribe --parallel 2

FROM python:3.12-slim-bookworm
RUN apt-get update && apt-get install -y --no-install-recommends \
    libstdc++6 libgomp1 && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /src/build/liblocalscribe.so /src/build/libsherpa-onnx-c-api.so* /src/build/libonnxruntime.so* ./
COPY server/localscribe.py LICENSE ./
COPY licenses/ licenses/
USER 10001:10001
ENTRYPOINT ["python", "-I", "-B", "/app/localscribe.py"]
CMD ["serve"]
