# Orbit Planning System

一个基于 Spring Boot 4 + 原生 ES Module / Vite 的遥感卫星任务规划平台，提供卫星跟踪、条带生成、覆盖仿真、任务规划、资源管理、系统管理六个模块。由旧系统 `sjzx_vgs`（JFinal + Servlet）迁移而来，轨道计算已从 Node.js 服务合并为纯 Java 实现。

> **授权提示**：本项目为**非商用**授权，禁止用于任何商业用途。详见 [LICENSE](LICENSE)。

## 技术栈

| 层 | 选型 |
|---|---|
| 后端 | Spring Boot 4.2.0 / JDK 21 / MyBatis-Plus / Spring Security + JWT |
| 数据库 | PostgreSQL（含 PostGIS 几何字段） |
| 轨道计算 | 自研 SGP4（Satrec）、JTS 几何分析，纯 Java 无 Node 运行时依赖 |
| 前端 | 原生 ES Module + Vite 8，`vite-plugin-singlefile` 产出单文件 `index.html` |
| 地图 | Cesium / CEZML 实体组，本地静态资源 |

## 环境要求

- JDK 21（Boot 4 要求 Java 17+）
- Maven 3.6.3+（Boot 4 的 `maven-resources-plugin` 要求）
- Node.js 18+（前端构建）
- PostgreSQL，数据库名 `vgs_dz`，表结构沿用旧系统

## 快速开始

```bash
# 1. 后端：构建并启动（默认 127.0.0.1:8081）
mvn -DskipTests package
java -jar target/orbit-planning-system-0.0.1-SNAPSHOT.jar

# 2. 前端：安装依赖并构建（产物写回 web/index.html）
cd web
npm install
npm run build

# 3. 用任意静态服务器托管 web/ 目录（例如 8090 端口）
#    访问 http://127.0.0.1:8090/index.html
```

本地默认账号：`admin / 111111`（仅开发环境，生产必须修改）。
健康检查：`GET http://127.0.0.1:8081/health`。

前端开发模式：`cd web && npm run dev`，Vite 热更新运行在 5173 端口。

构建产物在 `web/dist/`，目录结构为 `index.html` + `assets/`，**可直接作为静态站点整体部署**
（`index.html` 已内联 JS/CSS，`assets/` 包含 Cesium、贴图、模型等运行时资源）。
`web/index.html` 是同步回根目录的同一份文件，供本地 8090 服务使用。

## 配置

所有配置集中在 `src/main/resources/application.yml`：

- `server.port`：后端端口，默认 8081
- `spring.datasource`：PostgreSQL 连接，默认 `127.0.0.1:5432/vgs_dz`
- `auth.mode`：`local`（本地 `sys_user` 登录）/ `sso`（统一认证扩展点）
- `auth.jwt.secret` / `expire-minutes`：JWT 签名密钥与有效期（默认 12 小时），**生产必须替换**
- `crypto.enabled` / `crypto.provider` / `crypto.local.key`：字段级 SM4 加解密，密钥**生产必须从环境变量注入**
- `vgs.strip.*`：条带缓存定时任务（默认关闭，手动触发接口 `POST /api/tasks/strip/generate`）

## 目录结构

```
Orbit_Planning_System/
├── pom.xml                          依赖清单
├── src/main/java/com/gisnomad/vgs/
│   ├── OrbitPlanningSystemApplication.java  启动类
│   ├── auth/                        认证：策略、JWT、实时权限、Controller
│   ├── crypto/                      字段级 SM4 加解密、加密机适配
│   ├── orbital/                     轨道计算：SGP4、坐标变换、条带与覆盖分析
│   ├── task/                        长任务异步接口、定时任务
│   ├── planning/ resource/ system/  规划 / 资源 / 系统管理
│   └── common/ config/ mapper/      统一响应、安全配置、数据访问
├── src/main/resources/application.yml
├── web/
│   ├── src/main.js                  前端入口
│   ├── src/core/                    state / api / auth / nav / utils
│   ├── src/modules/                 globe / track / simulation / planning /
│   │                                manage / resource / system / geo-tools / forecast
│   ├── src/styles/                  按业务拆分的 CSS
│   ├── src/vendor/                  PerspectiveTransform
│   ├── scripts/build/postbuild.js   构建后处理（占位符替换 + 产物回写）
│   ├── scripts/regression/          回归测试脚本
│   ├── index.template.html          Vite 入口模板
│   ├── index.html                   构建产物（单文件，直接部署）
│   └── assets/                      Cesium 与地球贴图静态资源
└── docs/                            设计与迁移文档
```

前端维护只改 `web/src/`，然后 `npm run build` 重新生成 `web/index.html`；`web/index.html` 是构建产物，不要直接编辑。

## 主要接口

| 路径 | 说明 |
|---|---|
| `POST /api/auth/login` | 登录，返回 JWT |
| `GET /api/auth/me` | 当前用户与**实时**权限（改权限无需重新登录） |
| `GET /health` | 健康检查 |
| `POST /api/tasks/simulation` | 提交覆盖仿真（异步，带幂等） |
| `POST /api/tasks/strip/generate` | 生成条带缓存 |
| `GET /api/tasks/{id}` / `/result` | 任务进度 / 结果 |
| `GET /api/orbital/satellites` | 卫星列表（含载荷与 TLE，按卫星去重） |
| `/api/resource/*`、`/api/system/*`、`/api/planning/*` | 资源、系统管理、规划接口（按权限码控制） |

前后端分离部署时，后端已配置 CORS 便于开发联调；生产环境请收紧到指定来源。

## 回归测试

```bash
cd web
npm run test:api   # 权限实时生效 + 卫星去重（需后端已启动）
npm run test:ui    # 浏览器冒烟 + 菜单权限（需后端与前端页面已启动）
```

## IDE 运行脚本的注意事项

部分老版本 JetBrains IDE（IDEA / WebStorm < 2021.1）在点击 package.json 里的脚本运行按钮时，
会自动追加 `--scripts-prepend-node-path=auto`。该参数在 npm 7 已废弃，npm 10 会直接报
`EUNKNOWNCONFIG: Unknown cli flag`，命令行直接执行则不受影响。

解决办法（任选其一）：

1. 升级 IDE 到 2021.1 或更高版本；
2. 在 IDE 内置终端直接执行 `npm run dev` / `npm run build`，不点脚本旁的绿色三角；
3. 自定义运行配置：`Run → Edit Configurations → + → Shell Script`，命令填 `npm run dev`，
   工作目录设为 `web/`。

## 设计文档

- `docs/authentication-design.md`：认证与统一认证扩展
- `docs/encryption-design.md`：字段级加密与密评
- `docs/node-migration-design.md`：Node.js 算法服务迁移与对拍记录
- `docs/frontend-architecture.md`：前端六模块交互设计
- `docs/external-interfaces.md`：保留给数据中台的外部接口清单

## 第三方组件

Cesium、地球贴图等静态资源的版权归各自作者所有，仅随本项目提供运行所需副本，其使用遵循各自原始许可；本项目授权不覆盖上述第三方资源。
