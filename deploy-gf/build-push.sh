#!/usr/bin/env bash
# ============================================================
# 构建并推送 FunctionGraph 镜像到华为云 SWR（华南-广州）
#
# 前置条件：
#   1. 已装 docker 且 daemon 已启动（docker info 能成功）
#   2. 已在 SWR 控制台创建组织（如 llmai）
#   3. 已从 SWR 页面「登录指令」复制 docker login 命令执行过
#
# 用法（项目根或 deploy-gf 目录下都行，脚本会自己定位到项目根）：
#   bash deploy-gf/build-push.sh              # 默认 tag 为当天日期时间
#   ./deploy-gf/build-push.sh
#   cd deploy-gf && ./build-push.sh
#   TAG=v2 bash deploy-gf/build-push.sh       # 自定义 tag
#   ORG=myorg REGION=cn-south-4 bash deploy-gf/build-push.sh
#
# 说明：docker build 的构建上下文必须是项目根（要拷全部模块源码），
# 所以脚本开头会 cd 到 deploy-gf 的上一级目录，不依赖调用时所在目录。
#
# 架构说明：FunctionGraph 容器镜像函数跑在 x86_64，Apple Silicon 机器默认产出 arm64 镜像，
# 推上去会报 exec format error / CreateContainerError。因此这里显式指定 linux/amd64，
# 目标平台不同时用 PLATFORM=linux/arm64 覆盖。
# ============================================================
set -euo pipefail

# 定位项目根：脚本所在目录的上一级（构建上下文必须是项目根）
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "${PROJECT_ROOT}"

ORG="${ORG:-llmai}"
REGION="${REGION:-cn-south-4}"
IMAGE="${IMAGE:-llmai-app}"
TAG="${TAG:-$(date +%Y%m%d-%H%M)}"
PLATFORM="${PLATFORM:-linux/amd64}"
DOCKERFILE="deploy-gf/Dockerfile.fg"
PROD_YML="app/src/main/resources/application-prod.yml"
REGISTRY="swr.${REGION}.myhuaweicloud.com"
FULL_IMAGE="${REGISTRY}/${ORG}/${IMAGE}:${TAG}"

# 顶层 pom 不在说明目录结构不对（脚本没放在 <项目根>/deploy-gf/ 下）
if [ ! -f "pom.xml" ]; then
  echo "❌ ${PROJECT_ROOT} 下没有 pom.xml，请把脚本放在 <项目根>/deploy-gf/ 目录里"
  exit 1
fi

if [ ! -f "${DOCKERFILE}" ]; then
  echo "❌ 找不到 ${DOCKERFILE}"
  exit 1
fi

# daemon 没起时 docker build 只会甩一句 socket 连接失败，这里提前拦一道
if ! command -v docker >/dev/null 2>&1; then
  echo "❌ 未找到 docker 命令，请先安装并启动 Docker Desktop"
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "❌ docker daemon 未启动（docker info 失败），请先启动 Docker Desktop"
  exit 1
fi

# 缺 .dockerignore 时构建上下文会把 .git/ target/ logs/ ai_image_files/ .env 全部上传：
# 上下文会从 100MB+ 起步。若后续补 .dockerignore，注意
# 【不能排除 .env】——镜像靠它提供 prod 配置
if [ ! -f ".dockerignore" ]; then
  echo "⚠️  未找到 .dockerignore：本次构建上下文包含 .git/ target/ logs/，构建会明显变慢。"
fi
# FunctionGraph 不支持挂载卷，.env 必须打进镜像，否则容器起来就因占位符解析失败而退出
if [ ! -f ".env" ]; then
  echo "❌ 找不到 .env：镜像需要把配置打进去（函数不支持挂载卷）"
  echo "   先复制模板并填好真实值：cp .env.example .env"
  exit 1
fi

if [ ! -f "${PROD_YML}" ]; then
  echo "❌ 找不到 ${PROD_YML}，无法校验配置完整性"
  exit 1
fi

# prod profile 里无默认值的 ${VAR} 都必须存在于 .env，否则 Spring 起不来（Could not resolve placeholder）
if [ "${SKIP_ENV_CHECK:-0}" != "1" ]; then
  REQUIRED_VARS=$(grep -oE '\$\{[^}]*\}' "${PROD_YML}" | sed -E 's/^\$\{//; s/\}$//' | grep -v ':' | sort -u)
  PROVIDED_VARS=$(grep -oE '^[A-Za-z_][A-Za-z0-9_]*=' ".env" | sed 's/=$//' | sort -u)
  MISSING_VARS=$(comm -23 <(printf '%s\n' "${REQUIRED_VARS}") <(printf '%s\n' "${PROVIDED_VARS}") || true)
  if [ -n "${MISSING_VARS}" ]; then
    echo "❌ .env 缺少 prod profile 必填变量，容器启动会因占位符解析失败而退出："
    while IFS= read -r name; do
      [ -n "${name}" ] && echo "   - ${name}"
    done <<< "${MISSING_VARS}"
    echo "   补齐后重跑；确认跳过校验可加 SKIP_ENV_CHECK=1"
    exit 1
  fi
fi

echo "⚠️  .env 会以明文打进镜像层，有该镜像拉取权限的人都能读出密钥；如需收紧改用函数环境变量。"

# 基础镜像换源：国内直连 docker.io 极慢，可传入加速器地址（需先 docker login 该加速器）
# 例：MAVEN_IMAGE=docker.xuanyuan.run/library/maven:3.9-eclipse-temurin-21 \
#     JRE_IMAGE=docker.xuanyuan.run/library/eclipse-temurin:21-jre-alpine ./build-push.sh
BUILD_ARGS=""
[ -n "${MAVEN_IMAGE:-}" ] && BUILD_ARGS="${BUILD_ARGS} --build-arg MAVEN_IMAGE=${MAVEN_IMAGE}"
[ -n "${JRE_IMAGE:-}" ] && BUILD_ARGS="${BUILD_ARGS} --build-arg JRE_IMAGE=${JRE_IMAGE}"

if [ -n "${BUILD_ARGS}" ]; then
  echo "==> 基础镜像源：${MAVEN_IMAGE:-默认 maven} / ${JRE_IMAGE:-默认 jre}"
fi

echo "==> 构建镜像：${IMAGE}:${TAG}（platform=${PLATFORM}）"
# BUILD_ARGS 里的值都是无空格的镜像地址，靠分词展开（兼容 macOS 自带的 bash 3.2）
# 同名镜像已存在则跳过构建（本地缓存未清场景，重复执行直接推），避免每次都重编；--force 强制重建
if [ "${FORCE:-0}" != "1" ] && docker image inspect "${IMAGE}:${TAG}" >/dev/null 2>&1; then
  echo "==> 本地已有镜像 ${IMAGE}:${TAG}，跳过构建（FORCE=1 强制重建）"
else
  docker build --platform "${PLATFORM}" ${BUILD_ARGS} -f "${DOCKERFILE}" -t "${IMAGE}:${TAG}" .
fi

echo "==> 打标签：${FULL_IMAGE}"
docker tag "${IMAGE}:${TAG}" "${FULL_IMAGE}"

echo "==> 推送到 SWR（未登录会失败，请先在 SWR 页面复制登录指令执行）"
docker push "${FULL_IMAGE}"

echo
echo "✅ 推送完成，在 FunctionGraph 创建函数时这样填："
echo "   创建方式   ：容器镜像"
echo "   函数类型   ：HTTP函数"
echo "   区域       ：华南-广州（cn-south-4，必须与镜像同区域）"
echo "   函数名称   ：llmai-app"
echo "   容器镜像URL：${FULL_IMAGE}"
echo "   内存/超时  ：1024MB / 60s"
echo "   访问公网   ：开启"
echo "   配置来源   ：已随镜像打包 /opt/llmai/.env（函数不支持挂载卷）"