# 以仓库根目录为构建上下文，前端资源由应用容器同源提供
FROM node:22-alpine AS web
WORKDIR /web
COPY frontend/package*.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM mcr.microsoft.com/dotnet/sdk:10.0 AS build
WORKDIR /work
COPY src/Api/*.csproj src/Api/
COPY src/face/*.csproj src/face/
RUN dotnet restore src/Api -r linux-x64
COPY src/Api/*.cs src/Api/messages.json src/Api/
COPY src/face/*.cs src/face/
COPY src/db/*.sql src/db/
RUN dotnet publish src/Api -c Release -r linux-x64 --no-self-contained --no-restore -o /out

FROM mcr.microsoft.com/dotnet/aspnet:10.0 AS runtime
# DlibDotNet 的 Linux 原生依赖
RUN apt-get update && apt-get install -y --no-install-recommends libx11-6 libopenblas0-pthread curl && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /out/ ./
COPY --from=web /web/dist/ wwwroot/
ENV ASPNETCORE_HTTP_PORTS="" PORT=8080 BIND_ADDRESS=0.0.0.0 OPENBLAS_NUM_THREADS=1
RUN mkdir -p /var/lib/attendance/photos && chown "$APP_UID" /var/lib/attendance/photos && chmod 700 /var/lib/attendance/photos
ENV MANAGED_PHOTO_STORE=/var/lib/attendance/photos
USER $APP_UID
EXPOSE 8080
ENTRYPOINT ["dotnet","Attendance.Api.dll"]
