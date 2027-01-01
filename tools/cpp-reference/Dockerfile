# Writes the reference results of C++ Clipper2 that ReferenceTest compares with. Run in the root of the repository:
#   docker build -o src/commonTest/resources/reference tools/cpp-reference
FROM debian:trixie-slim AS build
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates cmake g++ git libgtest-dev ninja-build

# The port target, see docs/porting-status.md
ARG CLIPPER2_COMMIT=f7b9c8b
RUN git clone -q https://github.com/PolyClipping/Clipper2 /clipper2 && git -C /clipper2 checkout -q $CLIPPER2_COMMIT
RUN cmake -S /clipper2/CPP -B /build -G Ninja -DCMAKE_BUILD_TYPE=Release -DUSE_EXTERNAL_GTEST=ON \
        -DCLIPPER2_EXAMPLES=OFF -DCLIPPER2_USINGZ=OFF \
    && cmake --build /build \
    && cd /clipper2/Tests && /build/ClipperTests --gtest_brief=1

COPY generate.cpp /generator/
RUN g++ -std=c++17 -O2 -ffp-contract=off -Wall -I/clipper2/CPP/Clipper2Lib/include -I/clipper2/CPP/Utils \
        /generator/generate.cpp /clipper2/CPP/Utils/ClipFileLoad.cpp /build/libClipper2.a -o /generator/generate \
    && mkdir /out && /generator/generate /clipper2/Tests /out

FROM scratch
COPY --from=build /out/ /
