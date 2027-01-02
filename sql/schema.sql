-- 网约车派单系统建表语句（与当前代码保持一致）
-- 新环境（如云服务器）直接执行本文件；已有数据库的变更见 docs/PROGRESS.md 的"数据库变更记录"

CREATE DATABASE IF NOT EXISTS ride_dispatch DEFAULT CHARACTER SET utf8mb4;
USE ride_dispatch;

CREATE TABLE IF NOT EXISTS driver (
  id           BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '司机ID',
  name         VARCHAR(32)  NOT NULL COMMENT '姓名',
  phone        VARCHAR(20)  NOT NULL COMMENT '手机号',
  car_plate    VARCHAR(16)  NOT NULL COMMENT '车牌号',
  car_model    VARCHAR(32)  NOT NULL COMMENT '车型',
  car_color    VARCHAR(16)  NOT NULL COMMENT '车身颜色',
  service_type TINYINT      NOT NULL COMMENT '1快车 2专车',
  status       TINYINT      NOT NULL DEFAULT 0 COMMENT '0离线 1空闲 2已派单 3服务中',
  created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_phone (phone)
) COMMENT '司机表';

CREATE TABLE IF NOT EXISTS passenger (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '乘客ID',
  created_at DATETIME NOT NULL
) COMMENT '乘客表：游客登录时插一行，用自增主键分配唯一 id' AUTO_INCREMENT = 10000000;

CREATE TABLE IF NOT EXISTS ride_order (
  id            BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '订单ID',
  passenger_id  BIGINT        NOT NULL COMMENT '乘客ID',
  request_id    VARCHAR(64)   NULL COMMENT '幂等键：同一乘客的同一个请求重复提交只生成一单（叫车助手用确认卡 id）',
  driver_id     BIGINT        NULL COMMENT '司机ID，派单后才有',
  service_type  TINYINT       NOT NULL COMMENT '1快车 2专车',
  status        TINYINT       NOT NULL DEFAULT 10 COMMENT '10待派单 20已派单 30已接单 40接驾中 50司机已到达 60行程中 70已完成 80已取消',
  start_lng     DECIMAL(10,6) NOT NULL,
  start_lat     DECIMAL(10,6) NOT NULL,
  start_address VARCHAR(128)  NOT NULL,
  end_lng       DECIMAL(10,6) NOT NULL,
  end_lat       DECIMAL(10,6) NOT NULL,
  end_address   VARCHAR(128)  NOT NULL,
  estimated_fee DECIMAL(10,2) NULL COMMENT '预估费用',
  cancel_by     TINYINT       NULL COMMENT '1乘客 2司机 3系统',
  cancel_reason VARCHAR(64)   NULL,
  cancel_fee    DECIMAL(10,2) NULL COMMENT '取消费',
  created_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  dispatched_at DATETIME      NULL COMMENT '派单时间',
  accepted_at   DATETIME      NULL,
  arrived_at    DATETIME      NULL,
  picked_up_at  DATETIME      NULL,
  completed_at  DATETIME      NULL,
  cancelled_at  DATETIME      NULL,
  updated_at    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  ongoing_passenger_id BIGINT GENERATED ALWAYS AS (IF(status IN (70, 80), NULL, passenger_id)) STORED
                COMMENT '订单进行中时等于乘客ID，结束后为NULL；配合唯一索引保证一个乘客只有一个进行中的订单',
  KEY idx_passenger (passenger_id),
  KEY idx_driver (driver_id),
  KEY idx_status_created (status, created_at),
  UNIQUE KEY uk_ongoing_passenger (ongoing_passenger_id),
  UNIQUE KEY uk_passenger_request (passenger_id, request_id)
) COMMENT '订单表';

CREATE TABLE IF NOT EXISTS order_reject (
  id         BIGINT PRIMARY KEY AUTO_INCREMENT,
  order_id   BIGINT   NOT NULL,
  driver_id  BIGINT   NOT NULL,
  reason     TINYINT  NOT NULL COMMENT '1主动拒单 2超时未响应',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_order_driver (order_id, driver_id)
) COMMENT '拒单记录表';

CREATE TABLE IF NOT EXISTS assistant_trace (
  id                BIGINT PRIMARY KEY AUTO_INCREMENT,
  session_id        VARCHAR(36)   NULL COMMENT '线上：一次叫车对话（从第一句到下单或放弃）；评测：一次评测运行',
  passenger_id      BIGINT        NOT NULL,
  source            VARCHAR(8)    NOT NULL COMMENT 'ONLINE 线上 / EVAL 评测',
  user_text         VARCHAR(200)  NULL COMMENT '乘客原话；点候选按钮时为空',
  choice_index      INT           NULL COMMENT '点了第几个候选',
  prompt_version    VARCHAR(32)   NULL COMMENT '提示词版本；这一轮没调模型时为空',
  model_input       VARCHAR(2000) NULL COMMENT '实际发给模型的内容（对话状态 + 原话，不含固定的系统提示词）',
  model_output      VARCHAR(500)  NULL COMMENT '模型输出的意图（JSON）',
  agent             JSON          NULL COMMENT 'ReAct 的过程：每一步查了什么、打回几次、调了几次模型、token；没走 ReAct 时为空',
  outcome           VARCHAR(16)   NULL COMMENT '代码的决定：CARD/NEED_CHOICE/ASK_FROM/ASK_TO/NOT_FOUND/NOT_SUPPORTED/DEPART_LATER/REPROMPT/ANSWERED/FALLBACK/CANCEL_CARD/NO_ORDER/ERROR；评测只测理解，为空',
  card_id           VARCHAR(36)   NULL COMMENT '这一轮生成的确认卡 id，等于订单的 request_id，用来串到订单',
  ordered           TINYINT(1)    NOT NULL DEFAULT 0 COMMENT '这张确认卡后来下单了没有。单独存，因为线上已结束的订单 24 小时就删，去订单表里数会越数越少',
  reply_text        VARCHAR(500)  NULL COMMENT '回给乘客的话',
  model_ms          INT           NULL COMMENT '调模型耗时',
  map_ms            INT           NULL COMMENT '查高德耗时（一轮可能查起点、终点两次，累加）；没查为空',
  total_ms          INT           NOT NULL COMMENT '整轮耗时',
  prompt_tokens     INT           NULL,
  completion_tokens INT           NULL,
  error_code        INT           NULL COMMENT '出错时的错误码',
  eval_case         VARCHAR(32)   NULL COMMENT '评测用例编号',
  eval_pass         TINYINT(1)    NULL COMMENT '评测是否通过',
  created_at        DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  KEY idx_session (session_id),
  KEY idx_passenger_time (passenger_id, created_at),
  KEY idx_created (created_at)
) COMMENT '叫车助手每一轮对话的记录（30 天后删除）';

CREATE TABLE IF NOT EXISTS rule_vector (
  text_hash  CHAR(32)    PRIMARY KEY COMMENT '模型名 + 规则内容的 MD5。内容或模型变了，指纹就变，自然会重新算',
  vector     BLOB        NOT NULL COMMENT '1024 个 float，共 4 KB',
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3)
) COMMENT '规则的向量。只是缓存，删光了重启会重新算';
