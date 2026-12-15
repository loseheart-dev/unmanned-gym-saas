# 小程序 54 个接口对照

以小程序篇的路径和方法为范围。前 49 项与仓库 api/openapi.v1.yaml 对照，人脸 5 项与 FaceController 对照。公共前缀为 `/api/v1/app`。

下表列出前端调用位置与限制。全部真实接口仍须用后端环境逐项联调。本地模拟数据与界面验证不代表真实调用通过。

| 序号 | 方法与路径 | 功能 | 页面 | 前端文件 | 备注 |
|---|---|---|---|---|---|
| 1 | `POST /auth/wechat-login` | 微信登录 | 登录 | index.vue | 需微信应用配置 |
| 2 | `POST /auth/logout` | 退出顾客全部登录 | 我 | index.vue | — |
| 3 | `GET /me` | 读取本人资料 | 资料与隐私 | index.vue | — |
| 4 | `PATCH /me` | 修改本人昵称 | 资料与隐私 | index.vue | — |
| 5 | `POST /me/phone-binding` | 绑定已验证手机号 | 资料与隐私 | index.vue | 当前后端仅测试账号 |
| 6 | `DELETE /me/phone-binding` | 解除手机号绑定 | 资料与隐私 | index.vue | — |
| 7 | `POST /auth/phone-challenges` | 发起短信登录挑战 | 手机号登录 | index.vue | 依赖短信服务 |
| 8 | `POST /auth/phone-login` | 手机号登录 | 手机号登录 | index.vue | 依赖短信服务 |
| 9 | `GET /stores` | 公开营业门店列表 | 场馆和时段 | index.vue | — |
| 10 | `GET /stores/{storeId}` | 门店详情 | 场馆和时段 | index.vue | — |
| 11 | `GET /stores/{storeId}/slots` | 查询某日时段 | 场馆和时段 | index.vue | — |
| 12 | `GET /merchant-relations` | 本人商家关系列表 | 商家与信用 | details.vue | — |
| 13 | `GET /merchants/{merchantId}/relationship` | 本人某商家的信用及欠费 | 商家与信用 | details.vue | — |
| 14 | `GET /merchants/{merchantId}/credit-events` | 本人信用流水 | 商家与信用 | details.vue | — |
| 15 | `POST /orders` | 创建待支付预约 | 预约及我的预约 | index.vue | — |
| 16 | `GET /orders` | 本人跨商家订单 | 预约及我的预约 | index.vue | — |
| 17 | `GET /orders/{orderId}` | 本人订单详情 | 预约及我的预约 | index.vue | — |
| 18 | `POST /orders/{orderId}/mock-payment` | 模拟支付或余额支付预约费 | 预约及我的预约 | index.vue | — |
| 19 | `POST /orders/{orderId}/cancellation` | 申请取消预约 | 预约及我的预约 | index.vue | — |
| 20 | `POST /orders/{orderId}/benefit-confirmation` | 确认卡预约权益 | 预约及我的预约 | index.vue | — |
| 21 | `GET /merchants/{merchantId}/card-products` | 公开卡产品列表 | 卡 · 购买新卡 | index.vue | — |
| 22 | `GET /merchants/{merchantId}/card-products/{productId}` | 公开卡产品详情 | 卡 · 购买新卡 | details.vue | — |
| 23 | `POST /member-cards` | 创建购卡单 | 卡 · 购买新卡 | index.vue | — |
| 24 | `GET /member-cards` | 本人持有卡列表 | 卡 · 我的卡 | index.vue | — |
| 25 | `GET /member-cards/{cardId}` | 本人持有卡详情 | 卡 · 我的卡 | index.vue | — |
| 26 | `POST /member-cards/{cardId}/mock-payment` | 模拟购卡支付 | 卡 · 我的卡 | index.vue | — |
| 27 | `POST /member-cards/{cardId}/cancellation` | 取消未付款购卡单 | 卡 · 我的卡 | index.vue | — |
| 28 | `GET /member-cards/{cardId}/refund-eligibility` | 查询退卡资格和依赖 | 卡 · 我的卡 | index.vue | — |
| 29 | `POST /member-cards/{cardId}/refund-request` | 提交退卡申请 | 卡 · 我的卡 | index.vue | — |
| 30 | `GET /member-cards/{cardId}/refund-request` | 查询退卡处理进度 | 卡 · 我的卡 | index.vue | — |
| 31 | `GET /member-cards/{cardId}/ledger` | 本人卡权益流水 | 权益流水 | index.vue | — |
| 32 | `GET /wallet` | 本人模拟钱包余额 | 卡 · 钱包 | index.vue | — |
| 33 | `GET /wallet/ledger` | 本人模拟钱包流水 | 卡 · 钱包 | index.vue | — |
| 34 | `GET /access-points/{scanCode}` | 解析入口二维码 | 到场开门 | index.vue | 需门店二维码 |
| 35 | `POST /orders/{orderId}/open-requests` | 申请订单开门 | 到场开门 | index.vue | 依赖设备服务 |
| 36 | `GET /device-operations/{operationId}` | 查询本人开门结果 | 到场开门 | index.vue | 异步处理中轮询 |
| 37 | `POST /visits` | 本人确认入场 | 确认入场 | index.vue | — |
| 38 | `GET /visits` | 查询本人到店记录 | 全部账单 | index.vue | — |
| 39 | `GET /visits/current` | 查询门店当前到店 | 今天 | index.vue | — |
| 40 | `GET /visits/{visitId}` | 查询本人到店详情 | 训练及结算 | index.vue | — |
| 41 | `POST /visits/{visitId}/finish` | 结束锻炼并结算 | 训练及结算 | index.vue | — |
| 42 | `GET /orders/{orderId}/access` | 查询订单连续通行状态 | 到场开门 | index.vue | — |
| 43 | `POST /access-credentials/{credentialId}/secret` | 查看临时密码 | 到场开门 | index.vue | OpenAPI 已定义，Java 路由尚缺 |
| 44 | `GET /visits/{visitId}/settlement` | 查询预估或最终账单 | 账单详情 | index.vue | — |
| 45 | `POST /visits/{visitId}/mock-overtime-payment` | 模拟补缴超时欠费 | 账单详情 | index.vue | 仅待补缴且无需复核时显示 |
| 46 | `GET /payments` | 查询本人收退款流水 | 卡 · 收退款记录 | index.vue | — |
| 47 | `GET /payments/{paymentId}` | 查询本人收退款详情 | 卡 · 收退款记录 | details.vue | — |
| 48 | `GET /visits/{visitId}/settlement/revisions` | 查询本人账单修订历史 | 账单详情 · 结算修订 | details.vue | — |
| 49 | `GET /me/billing-history` | 查询本人混合账单 | 月度账单 | details.vue | — |
| 50 | `GET /merchants/{merchantId}/face-consent` | 人脸通行授权条款 | 人脸通行 | details.vue | — |
| 51 | `GET /face-profiles` | 本人授权列表 | 人脸通行 | details.vue | — |
| 52 | `GET /face-profiles/{profileId}` | 授权详情 | 人脸通行 | details.vue | — |
| 53 | `POST /face-profiles` | 录入人脸 | 人脸通行 | details.vue + api.js | 后端暂不接受照片，演示仅生成记录 |
| 54 | `DELETE /face-profiles/{profileId}` | 申请撤销与删除 | 人脸通行 | details.vue | — |
