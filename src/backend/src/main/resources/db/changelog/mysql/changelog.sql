--liquibase formatted sql

--changeset 1.1:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;

--
-- Table structure for table `event_message`
--

DROP TABLE IF EXISTS `notification_has_recipient`;
DROP TABLE IF EXISTS `notification`;
DROP TABLE IF EXISTS `content`;
DROP TABLE IF EXISTS `message`;
DROP TABLE IF EXISTS `recipient`;
DROP TABLE IF EXISTS `event_notification_has_event_recipient`;
DROP TABLE IF EXISTS `event_notification`;
DROP TABLE IF EXISTS `event_content`;
DROP TABLE IF EXISTS `event_message`;
DROP TABLE IF EXISTS `event_recipient`;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8 */;
CREATE TABLE `event_message` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `name` varchar(128) NOT NULL,
  `type` varchar(128) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `id_UNIQUE` (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `event_message`
--

LOCK TABLES `event_message` WRITE;
/*!40000 ALTER TABLE `event_message` DISABLE KEYS */;
/*!40000 ALTER TABLE `event_message` ENABLE KEYS */;
UNLOCK TABLES;


--
-- Table structure for table `event_content`
--

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8 */;
CREATE TABLE `event_content` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `subject` varchar(128) NOT NULL,
  `body` varchar(1024) DEFAULT NULL,
  `language` varchar(128) NOT NULL,
  `event_message_id` int(11) NOT NULL,
  PRIMARY KEY (`id`, `event_message_id`),
  UNIQUE KEY `id_UNIQUE` (`id`),
  KEY `fk_event_content_event_message1_idx` (`event_message_id`),
  CONSTRAINT `fk_event_content_event_message1` FOREIGN KEY (`event_message_id`) REFERENCES `event_message` (`id`) ON DELETE NO ACTION ON UPDATE NO ACTION
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `event_content`
--

LOCK TABLES `event_content` WRITE;
/*!40000 ALTER TABLE `event_message` DISABLE KEYS */;
/*!40000 ALTER TABLE `event_event_message` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `event_notification`
--


/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8 */;
CREATE TABLE `event_notification` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `scheduler_id` int(11) NOT NULL,
  `name` varchar(45) DEFAULT NULL,
  `event_type` varchar(45) DEFAULT NULL,
  `event_message_id` int(11) NOT NULL,
  PRIMARY KEY (`id`,`scheduler_id`,`event_message_id`),
  UNIQUE KEY `id_UNIQUE` (`id`),
  KEY `fk_event_notification_scheduler1_idx` (`scheduler_id`),
  KEY `fk_event_notification_event_message1_idx` (`event_message_id`),
  CONSTRAINT `fk_event_notification_scheduler1` FOREIGN KEY (`scheduler_id`) REFERENCES `scheduler` (`id`) ON DELETE NO ACTION ON UPDATE NO ACTION,
  CONSTRAINT `fk_event_notification_event_message1` FOREIGN KEY (`event_message_id`) REFERENCES `event_message` (`id`) ON DELETE NO ACTION ON UPDATE NO ACTION
) ENGINE=InnoDB AUTO_INCREMENT=1 DEFAULT CHARSET=utf8;
/*!40101 SET character_set_client = @saved_cs_client */;



--
-- Dumping data for table `event_notification`
--

LOCK TABLES `event_notification` WRITE;
/*!40000 ALTER TABLE `event_notification` DISABLE KEYS */;
/*!40000 ALTER TABLE `event_notification` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `event_recipient`
--


/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8 */;
CREATE TABLE `event_recipient` (
  `id` int(11) NOT NULL AUTO_INCREMENT,
  `destination` varchar(128) NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `id_UNIQUE` (`id`)
) ENGINE=InnoDB AUTO_INCREMENT=3 DEFAULT CHARSET=utf8;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `event_recipient`
--

LOCK TABLES `event_recipient` WRITE;
/*!40000 ALTER TABLE `event_recipient` DISABLE KEYS */;
/*!40000 ALTER TABLE `event_recipient` ENABLE KEYS */;
UNLOCK TABLES;

--
-- Table structure for table `event_notification_has_event_recipient`
--

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!40101 SET character_set_client = utf8 */;
CREATE TABLE `event_notification_has_event_recipient` (
  `event_notification_id` int(11) NOT NULL,
  `event_recipient_id` int(11) NOT NULL,
  PRIMARY KEY (`event_notification_id`,`event_recipient_id`),
  KEY `fk_notification_has_recipient_notification1_idx` (`event_notification_id`),
  KEY `fk_notification_has_recipient_recipient1_idx` (`event_recipient_id`),
  CONSTRAINT `fk_notification_has_recipient_notification1` FOREIGN KEY (`event_notification_id`) REFERENCES `event_notification` (`id`) ON DELETE NO ACTION ON UPDATE NO ACTION,
  CONSTRAINT `fk_notification_has_recipient_recipient1` FOREIGN KEY (`event_recipient_id`) REFERENCES `event_recipient` (`id`) ON DELETE NO ACTION ON UPDATE NO ACTION
) ENGINE=InnoDB DEFAULT CHARSET=utf8;
/*!40101 SET character_set_client = @saved_cs_client */;

--
-- Dumping data for table `event_notification_has_event_recipient`
--

LOCK TABLES `event_notification_has_event_recipient` WRITE;
/*!40000 ALTER TABLE `event_notification_has_event_recipient` DISABLE KEYS */;
/*!40000 ALTER TABLE `event_notification_has_event_recipient` ENABLE KEYS */;
UNLOCK TABLES;


--changeset 1.1:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;

alter table detail add column if not exists lang varchar(3) not null default 'eng';

--changeset 1.1:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;

alter table connector add column if not exists icon  varchar(128);

--changeset 1.1:4 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE enhancement MODIFY expert_code varchar(1024);

--changeset 1.1:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE enhancement MODIFY expert_code TEXT;

--changeset 1.3:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
-- -----------------------------------------------------
-- Table `mydb`.`widget`
-- -----------------------------------------------------
CREATE TABLE IF NOT EXISTS `widget` (
  `id` INT NOT NULL,
  `name` VARCHAR(45) NULL,
  `icon` VARCHAR(45) NULL,
  `tooltipTranslationKey` VARCHAR(45) NULL,
  PRIMARY KEY (`id`),
  UNIQUE INDEX `id_UNIQUE` (`id` ASC),
  UNIQUE INDEX `name_UNIQUE` (`name` ASC))
ENGINE = InnoDB;

-- -----------------------------------------------------
-- Table `mydb`.`widget_setting`
-- -----------------------------------------------------
CREATE TABLE IF NOT EXISTS `widget_setting` (
  `id` INT NOT NULL AUTO_INCREMENT,
  `x_axis` INT NULL,
  `y_axis` INT NULL,
  `width` INT NULL,
  `height` INT NULL,
  `min_width` INT NULL,
  `min_height` INT NULL,
  `widget_id` INT NOT NULL,
  `user_id` INT(11) NOT NULL,
  PRIMARY KEY (`id`, `widget_id`),
  INDEX `fk_widget_setting_widget_idx` (`widget_id` ASC),
  INDEX `fk_widget_setting_user1_idx` (`user_id` ASC),
  CONSTRAINT `fk_widget_setting_widget`
    FOREIGN KEY (`widget_id`)
    REFERENCES `widget` (`id`)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION,
  CONSTRAINT `fk_widget_setting_user1`
    FOREIGN KEY (`user_id`)
    REFERENCES `opencelium`.`user` (`id`)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION)
ENGINE = InnoDB;

--changeset 1.3:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
LOCK TABLES `widget` WRITE;
/*!40000 ALTER TABLE `event_notification_has_event_recipient` DISABLE KEYS */;
INSERT INTO `widget` VALUES (1,'CONNECTION_OVERVIEW','cable','Connection Overview'), (2,'CURRENT_SCHEDULER','date_range','Current Scheduler'), (3,'MONITORING_BOARDS','analytics','Monitoring Boards');
/*!40000 ALTER TABLE `event_notification_has_event_recipient` ENABLE KEYS */;
UNLOCK TABLES;

--changeset 2.0:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
-- -----------------------------------------------------
-- Table `opencelium`.`business_layout`
-- -----------------------------------------------------
SET FOREIGN_KEY_CHECKS = 0;
DROP TABLE IF EXISTS `bl_svg_items` ;
DROP TABLE IF EXISTS `bl_arrows` ;
DROP TABLE IF EXISTS `business_layout` ;
SET FOREIGN_KEY_CHECKS = 1;

CREATE TABLE IF NOT EXISTS `business_layout` (
  `id` INT NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(45) NULL,
  `connection_id` INT(11) NOT NULL,
  PRIMARY KEY (`id`, `connection_id`),
  UNIQUE INDEX `id_UNIQUE` (`id` ASC),
  INDEX `fk_business_layout_connection_idx` (`connection_id` ASC),
  CONSTRAINT `fk_business_layout_connection`
    FOREIGN KEY (`connection_id`)
    REFERENCES `opencelium`.`connection` (`id`)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION)
ENGINE = InnoDB;


-- -----------------------------------------------------
-- Table `opencelium`.`bl_svg_items`
-- -----------------------------------------------------
CREATE TABLE IF NOT EXISTS `bl_svg_items` (
  `id` INT NOT NULL,
  `name` VARCHAR(45) NULL,
  `x_axis` INT NULL,
  `y_axis` INT NULL,
  `items` LONGTEXT NULL,
  `business_layout_id` INT NOT NULL,
  PRIMARY KEY (`id`, `business_layout_id`),
  INDEX `fk_svg_items_business_layout1_idx` (`business_layout_id` ASC),
  CONSTRAINT `fk_svg_items_business_layout1`
    FOREIGN KEY (`business_layout_id`)
    REFERENCES `business_layout` (`id`)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION)
ENGINE = InnoDB;


-- -----------------------------------------------------
-- Table `opencelium`.`bl_arrows`
-- -----------------------------------------------------
CREATE TABLE IF NOT EXISTS `bl_arrows` (
  `business_layout_id` INT NOT NULL,
  `arr_from` INT NOT NULL,
  `arr_to` INT NOT NULL,
  PRIMARY KEY (`business_layout_id`, arr_from, arr_to),
  UNIQUE KEY (`business_layout_id`,`arr_from`,`arr_to`),
  INDEX `fk_arrows_business_layout1_idx` (`business_layout_id`),
  CONSTRAINT `fk_arrows_business_layout1`
    FOREIGN KEY (`business_layout_id`)
    REFERENCES `business_layout` (`id`)
    ON DELETE NO ACTION
    ON UPDATE NO ACTION)
ENGINE = InnoDB;

--changeset 2.0:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE detail ADD COLUMN IF NOT EXISTS repo_user varchar(200);
ALTER TABLE detail ADD COLUMN IF NOT EXISTS repo_password varchar(200);

--changeset 2.0:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE scheduler ADD COLUMN IF NOT EXISTS debug_mode tinyint(4);

--changeset 2.0:4 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
UPDATE scheduler SET debug_mode = 1;

--changeset 2.0:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connector ADD COLUMN IF NOT EXISTS ssl_cert tinyint(4);
UPDATE connector SET ssl_cert = 0;

--changeset 2.1:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connector ADD COLUMN IF NOT EXISTS timeout INT NOT NULL;

--changeset 2.1:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE detail CHANGE IF EXISTS organisation organization varchar(100);

--changeset 2.1:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE enhancement MODIFY expert_var TEXT;

--changeset 2.3:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE detail ADD COLUMN IF NOT EXISTS theme_sync tinyint(4);
UPDATE detail SET theme_sync = 0;

--changeset 3.0:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
SELECT VERSION();

--changeset 3.1:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
SELECT VERSION();

--changeset 3.1:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
UPDATE event_content SET language="en" where language="eng";

--changeset 3.1.1:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
SELECT VERSION();

--changeset 3.1.2:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
SELECT VERSION();

--changeset 3.2:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE data_aggregator (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255),
    script LONGTEXT
);

--changeset 3.2:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE aggregator_argument (
    id INT AUTO_INCREMENT PRIMARY KEY,
    data_aggregator_id INT NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT,
    UNIQUE KEY unique_aggregator_argument_per_aggregator (data_aggregator_id, name),
    FOREIGN KEY (data_aggregator_id) REFERENCES data_aggregator(id)
);

--changeset 3.2:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE execution_argument (
    execution_id bigint(20) NOT NULL,
    aggregator_argument_id INT NOT NULL,
    arg_value VARCHAR(255),
    PRIMARY KEY (execution_id, aggregator_argument_id),
    FOREIGN KEY (execution_id) REFERENCES execution(id),
    FOREIGN KEY (aggregator_argument_id) REFERENCES aggregator_argument(id)
);

--changeset 3.2:4 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE data_aggregator ADD CONSTRAINT unique_name UNIQUE (name);

--changeset 3.2:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE data_aggregator ADD COLUMN is_active TINYINT(1);

--changeset 3.2:6 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE data_aggregator ALTER COLUMN is_active SET DEFAULT 1;

--changeset 3.2:7 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE webhook MODIFY COLUMN token LONGTEXT;

--changeset 3.2.1:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
SELECT VERSION();

--changeset 3.2.1:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connector CHANGE ssl_cert ssl_validation tinyint(4);

--changeset 3.2.1:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE event_recipient MODIFY COLUMN destination TEXT;

--changeset 4.0:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
SELECT VERSION();

--changeset 4.0:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table connection modify from_connector int null;

--changeset 4.0:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table connection modify to_connector int null;

--changeset 4.0:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table enhancement change name title varchar(255);

--changeset 4.0:6 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table enhancement change expert_code script text;

--changeset 4.0:7 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table enhancement change expert_var variables text;

--changeset 4.0:8 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table connection change name title varchar(128);

--changeset 4.0:9 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
create table if not exists connection_history(
    id BIGINT AUTO_INCREMENT PRIMARY KEY ,
    connection_id INT(11) NOT NULL ,
    user_id INT(11) NOT NULL,
    oc_version VARCHAR(10) NOT NULL,
    created TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    json_patch JSON,
    action  VARCHAR(45),
    CONSTRAINT fk_connection_history_connection FOREIGN KEY (connection_id) REFERENCES connection(id) ON DELETE CASCADE,
    FOREIGN KEY (user_id) REFERENCES user(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

--changeset 4.0:10 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
alter table enhancement change variables args text;

--changeset 4.0:12 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE category (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255),
    parent_category INT,
    FOREIGN KEY (parent_category) REFERENCES category(id)
);

----changeset 4.0:13 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
--ALTER TABLE connector CHANGE ssl_cert ssl_validation tinyint(4);

--changeset 4.0:13 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connection ADD COLUMN IF NOT EXISTS category_id INT NULL;

----changeset 4.0:15 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
--ALTER TABLE event_recipient MODIFY COLUMN destination TEXT;

--changeset 4.0:17 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE change_set_yml (
    id INT AUTO_INCREMENT PRIMARY KEY,
    version VARCHAR(20) NOT NULL,
    op VARCHAR(10) NOT NULL,
    value VARCHAR(255),
    path VARCHAR(255) NOT NULL,
    timestamp BIGINT NOT NULL,
    success bool default false
);
--changeset 4.0:18 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE secret_key_for_encoder (
    secret_key VARCHAR(1000) NOT NULL
);

--changeset 4.2:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE user
ADD COLUMN IF NOT EXISTS auth_method ENUM('LDAP', 'BASIC') NOT NULL DEFAULT 'BASIC',
ADD COLUMN IF NOT EXISTS totp_enabled BOOLEAN DEFAULT FALSE,
ADD COLUMN IF NOT EXISTS totp_secret_key VARCHAR(255);

--changeset 4.2:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
DROP TABLE IF EXISTS user_session;
CREATE TABLE IF NOT EXISTS user_session (
    session_id VARCHAR(255) NOT NULL PRIMARY KEY,
    user_id int(11) NOT NULL,
    ip_address VARCHAR(45),
    user_agent TEXT,
    created_at TIMESTAMP NOT NULL,
    last_accessed TIMESTAMP NOT NULL,
    is_active BOOLEAN DEFAULT TRUE,
    attempts INT DEFAULT 0,
    FOREIGN KEY (user_id) REFERENCES user(id) ON DELETE NO ACTION ON UPDATE NO ACTION
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

--changeset 4.2:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
LOCK TABLES `activity` READ, `user_session` WRITE;

INSERT INTO user_session (session_id, user_id, ip_address, user_agent, created_at, last_accessed, is_active, attempts)
SELECT
    UUID(),
    user_id,
    NULL,
    NULL,
    COALESCE(request_time, NOW()),
    COALESCE(request_time, NOW()),
    CASE WHEN is_locked = '1' THEN FALSE ELSE TRUE END,
    0
FROM activity;

UNLOCK TABLES;

--changeset 4.2:4 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
DROP TABLE IF EXISTS activity;

--changeset 4.2:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
INSERT INTO widget (id, name, icon, tooltipTranslationKey)
VALUES (4, 'SUBSCRIPTION_OVERVIEW', 'local_police', 'Subscription Overview');

--changeset 4.2:6 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
DROP TABLE IF EXISTS subscription;
DROP TABLE IF EXISTS activation_request;
DROP TABLE IF EXISTS operation_usage_history_detail;
DROP TABLE IF EXISTS operation_usage_history;
CREATE TABLE IF NOT EXISTS activation_request(
    id         VARCHAR(255) PRIMARY KEY,
    created_at TIMESTAMP    NOT NULL,
    hmac       VARCHAR(255) UNIQUE,
    ttl        INT UNSIGNED NOT NULL,
    status     ENUM ('PENDING', 'PROCESSED', 'EXPIRED') DEFAULT 'PENDING',
    active     BOOLEAN      NOT NULL,
    INDEX idx_hmac (hmac)
);

--changeset 4.2:7 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS subscription(
    id                    VARCHAR(255) PRIMARY KEY,
    subId                 VARCHAR(255) UNIQUE NOT NULL,
    license_id            VARCHAR(255) UNIQUE NOT NULL,
    created_at            TIMESTAMP    NOT NULL,
    license_key           VARCHAR(2048) NOT NULL,
    current_usage         BIGINT       NOT NULL,
    current_usage_hmac    VARCHAR(255) NOT NULL,
    active                BOOLEAN      NOT NULL,
    activation_request_id VARCHAR(255),
    FOREIGN KEY (activation_request_id) REFERENCES activation_request (id)
);

--changeset 4.2:8 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS operation_usage_history(
    id               BIGINT PRIMARY KEY AUTO_INCREMENT,
    subId            VARCHAR(255) NOT NULL,
    license_id       VARCHAR(255) NOT NULL,
    created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    total_usage      BIGINT       NOT NULL,
    connection_title VARCHAR(255) NOT NULL
);

--changeset 4.2:9 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS operation_usage_history_detail(
    id               BIGINT PRIMARY KEY AUTO_INCREMENT,
    start_date       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    operation_usage  BIGINT       NOT NULL,
    operation_usage_history_id BIGINT NOT NULL,
    FOREIGN KEY (operation_usage_history_id) REFERENCES operation_usage_history (id) ON DELETE CASCADE
);

--changeset 4.2:10 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS connection_editor_settings
(
    id                BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id           INT       NOT NULL,
    color_mode        VARCHAR(255) NOT NULL,
    process_text_size INT          NOT NULL,
    FOREIGN KEY (user_id) REFERENCES user (id) ON DELETE CASCADE
);

--changeset 4.2:11 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE user CHANGE totp_enabled totp_process_completed BOOLEAN DEFAULT FALSE;

--changeset 4.2:12 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
DELETE FROM role_has_permission WHERE role_id=2 AND component_id=4;
INSERT IGNORE INTO role_has_permission (role_id,component_id,permission_id) VALUES (2,6,1),(2,6,2),(2,6,3),(2,6,4);

--changeset 4.2:13 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE operation_usage_history ADD COLUMN from_invoker VARCHAR(255) NOT NULL;
ALTER TABLE operation_usage_history ADD COLUMN to_invoker VARCHAR(255) NOT NULL;
ALTER TABLE operation_usage_history ADD COLUMN modified_at TIMESTAMP NOT NULL;

--changeset 4.2:14 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE user ADD COLUMN IF NOT EXISTS username VARCHAR(255) DEFAULT NULL;
ALTER TABLE user DROP PRIMARY KEY;
ALTER TABLE user ADD PRIMARY KEY (id);
ALTER TABLE user MODIFY email varchar(45) DEFAULT NULL;

--changeset 4.2:15 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connection ADD COLUMN IF NOT EXISTS oc_version VARCHAR(20) DEFAULT NULL;

--changeset 4.3:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS masking_rule (
    id INT AUTO_INCREMENT PRIMARY KEY,
    rule_type ENUM ('REGEX', 'JSON_PATH', 'X_PATH') DEFAULT 'REGEX',
    expression TEXT,
    mask_pattern TEXT NOT NULL DEFAULT '[MASKED]',
    connection_id INT(11) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (connection_id) REFERENCES connection(id) ON DELETE CASCADE ON UPDATE CASCADE
);

--changeset 4.4:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE extra_ops (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    subscription_id VARCHAR(255) NOT NULL,
    start_date TIMESTAMP NOT NULL,
    end_date TIMESTAMP NOT NULL,
    status ENUM('ACTIVE','EXPIRED','CONSUMED','PENDING') NOT NULL,
    current_ops_usage BIGINT NOT NULL,
    current_ops_usage_hmac TEXT NOT NULL,
    total_ops_usage BIGINT NOT NULL DEFAULT 0,
    total_ops_usage_hmac TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    generated_at BIGINT NOT NULL,
    CONSTRAINT fk_subscription
        FOREIGN KEY (subscription_id)
        REFERENCES subscription(id)
);

--changeset 4.5:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `role` MODIFY COLUMN `name` VARCHAR(255) NOT NULL;

--changeset 4.5:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `role` MODIFY COLUMN `description` VARCHAR(5000) DEFAULT NULL;

--changeset 4.5:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `scheduler` MODIFY COLUMN `title` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:4 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `detail` MODIFY COLUMN `department` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `user` MODIFY COLUMN `email` VARCHAR(255) NOT NULL;

--changeset 4.5:6 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `detail` MODIFY COLUMN `name` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:7 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `detail` MODIFY COLUMN `organization` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:8 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `detail` MODIFY COLUMN `phone_number` VARCHAR(30) DEFAULT NULL;

--changeset 4.5:9 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `detail` MODIFY COLUMN `surname` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:10 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connection` MODIFY COLUMN `description` VARCHAR(5000) DEFAULT NULL;

--changeset 4.5:11 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connection` MODIFY COLUMN `title` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:12 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connector` MODIFY COLUMN `description` VARCHAR(5000) DEFAULT NULL;

--changeset 4.5:13 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connector` MODIFY COLUMN `invoker` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:14 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `data_aggregator` MODIFY COLUMN `script` TEXT;

--changeset 4.5:15 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `enhancement` MODIFY COLUMN `script` TEXT DEFAULT NULL;

--changeset 4.5:16 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `event_content` MODIFY COLUMN `subject` VARCHAR(255) NOT NULL;

--changeset 4.5:17 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `event_content` MODIFY COLUMN `body` TEXT DEFAULT NULL;

--changeset 4.5:18 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `event_message` MODIFY COLUMN `name` VARCHAR(255) NOT NULL;

--changeset 4.5:19 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `event_notification` MODIFY COLUMN `name` VARCHAR(255) DEFAULT NULL;

--changeset 4.5:20 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE last_execution ADD COLUMN IF NOT EXISTS s_has_log tinyint(4) DEFAULT 0;
ALTER TABLE last_execution ADD COLUMN IF NOT EXISTS f_has_log tinyint(4) DEFAULT 0;

--changeset 4.5:21 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `enhancement` MODIFY COLUMN `script` TEXT DEFAULT NULL;

--changeset 4.5:22 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS invoker_sync (
    id INT AUTO_INCREMENT PRIMARY KEY,
    invoker_name TEXT NOT NULL,
    sp_invoker_file_name TEXT NOT NULL,
    invoker_content_hmac TEXT NOT NULL,
    manually_modified BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

--changeset 4.5:23 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE invoker_sync ADD COLUMN IF NOT EXISTS oc_invoker_file_name TEXT;

--changeset 4.5:24 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS online_sync_history (
    id INT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(255) NOT NULL,
    service VARCHAR(25) NOT NULL,
    details TEXT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

--changeset 4.8:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connection ADD COLUMN IF NOT EXISTS snapshot_id VARCHAR(30);

--changeset 4.8:2 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connection ADD COLUMN IF NOT EXISTS revision INT;

--changeset 4.8:3 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
INSERT INTO widget (id, name, icon, tooltipTranslationKey) VALUES (5, 'METRICS_OVERVIEW', 'dashboard', 'Metrics Overview');

--changeset 4.8:4 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
CREATE TABLE IF NOT EXISTS password_reset_token (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id INT(11) NOT NULL,
    token VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    is_used BOOLEAN DEFAULT FALSE,
    is_valid BOOLEAN DEFAULT TRUE,
    FOREIGN KEY (user_id) REFERENCES user(id) ON DELETE NO ACTION ON UPDATE NO ACTION
) ENGINE=InnoDB DEFAULT CHARSET=utf8;

--changeset 4.8:5 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE widget_setting ADD CONSTRAINT uq_widget_setting_widget_user UNIQUE (widget_id, user_id);

--changeset 4.8:6 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
INSERT IGNORE INTO widget_setting (
    x_axis,
    y_axis,
    width,
    height,
    min_width,
    min_height,
    widget_id,
    user_id
) VALUES
(0, 6, 6, 4, 6, 4, 1, 1),
(0, 2, 6, 4, 6, 4, 4, 1),
(0, 0, 12, 2, 12, 2, 5, 1),
(6, 2, 6, 4, 6, 4, 2, 1);

--changeset 4.8.1:1 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `enhancement` DROP FOREIGN KEY `fk_enhancement_connection1`;
ALTER TABLE `enhancement` ADD CONSTRAINT `fk_enhancement_connection1` FOREIGN KEY (`connection_id`) REFERENCES `connection` (`id`) ON DELETE CASCADE ON UPDATE NO ACTION;
--changeset 5.0:1 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connection` MODIFY COLUMN `to_connector` INT NULL;
--changeset 5.0:2 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `operation_usage_history` MODIFY COLUMN `to_invoker` VARCHAR(255) NULL;
--changeset 5.0:3 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `webhook` ADD CONSTRAINT `uq_webhook_uuid` UNIQUE (`uuid`);
--changeset 5.0:4 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connector` ADD COLUMN IF NOT EXISTS `last_test_passed` TINYINT(1) DEFAULT NULL;
ALTER TABLE `connector` ADD COLUMN IF NOT EXISTS `last_test_error` TEXT DEFAULT NULL;
--changeset 5.0:5 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `execution_argument` DROP FOREIGN KEY IF EXISTS `execution_argument_ibfk_1`;
ALTER TABLE `execution_argument` ADD CONSTRAINT `fk_execution_argument_execution1` FOREIGN KEY (`execution_id`) REFERENCES `execution` (`id`) ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE `execution` DROP FOREIGN KEY IF EXISTS `fk_execution_scheduler1`;
ALTER TABLE `execution` ADD CONSTRAINT `fk_execution_scheduler1` FOREIGN KEY (`scheduler_id`) REFERENCES `scheduler` (`id`) ON DELETE CASCADE ON UPDATE NO ACTION;

--changeset 5.0:6 stripComments:true splitStatements:true endDelimiter:;
INSERT IGNORE INTO role_has_permission (role_id,component_id,permission_id) VALUES (2,7,1),(2,7,2),(2,7,3),(2,7,4);

--changeset 5.0:7 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE connector CHANGE ssl_validation trust_certificate TINYINT(4) DEFAULT NULL;
--changeset 5.0:8 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connector` ADD COLUMN IF NOT EXISTS `status` VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN';
ALTER TABLE `connector` ADD COLUMN IF NOT EXISTS `last_checked_at` TIMESTAMP NULL DEFAULT NULL;
UPDATE `connector` SET `status` = CASE WHEN `last_test_passed` = 1 THEN 'UP'
                                       WHEN `last_test_passed` = 0 THEN 'DOWN'
                                       ELSE 'UNKNOWN' END;
ALTER TABLE `connector` DROP COLUMN IF EXISTS `last_test_passed`;

--changeset 5.0:9 stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE `connection` CHANGE COLUMN IF EXISTS `created_on` `created_at` TIMESTAMP NULL DEFAULT NULL;
ALTER TABLE `connection` CHANGE COLUMN IF EXISTS `modified_on` `modified_at` TIMESTAMP NULL DEFAULT NULL;
ALTER TABLE `connector` CHANGE COLUMN IF EXISTS `created_on` `created_at` TIMESTAMP NULL DEFAULT NULL;
ALTER TABLE `connector` CHANGE COLUMN IF EXISTS `modified_on` `modified_at` TIMESTAMP NULL DEFAULT NULL;

--changeset 5.1:1 runOnChange:true stripComments:true splitStatements:true endDelimiter:;
ALTER TABLE user MODIFY COLUMN IF EXISTS email VARCHAR(255) NULL DEFAULT NULL;

--changeset 5.1:2 stripComments:true splitStatements:true endDelimiter:;
-- Bring user language settings to ISO 639-1. Historically 'detail.lang' was created as
-- varchar(3) DEFAULT 'eng', so installations still carry the non-standard three-letter code and
-- every row inserted outside the application re-introduces it.
UPDATE `detail` SET `lang` = 'en' WHERE LOWER(TRIM(`lang`)) IN ('eng', 'en_us', 'en-us', 'english');
UPDATE `detail` SET `lang` = 'de' WHERE LOWER(TRIM(`lang`)) IN ('ger', 'deu', 'de_de', 'de-de', 'german');
UPDATE `detail` SET `lang` = 'en' WHERE `lang` IS NULL OR TRIM(`lang`) = '';
ALTER TABLE `detail` MODIFY COLUMN `lang` VARCHAR(35) NOT NULL DEFAULT 'en';

--changeset 5.1:3 stripComments:true splitStatements:true endDelimiter:;
-- Same normalization for notification template contents. Changeset 3.1:2 already mapped 'eng' to
-- 'en' once, but it neither covered the German spellings nor guarded against a collision. A row is
-- only renamed when the message has no content in the target language yet, so an install that
-- carries both spellings for one message keeps both rows and an administrator resolves it in the
-- UI - renaming here would produce two contents for the same language, of which
-- ExecutionAspect.triggerNotifications would pick an arbitrary one.
UPDATE `event_content` `ec`
  LEFT JOIN `event_content` `existing`
    ON `existing`.`event_message_id` = `ec`.`event_message_id`
   AND `existing`.`language` = 'en'
   AND `existing`.`id` <> `ec`.`id`
SET `ec`.`language` = 'en'
WHERE LOWER(TRIM(`ec`.`language`)) IN ('eng', 'en_us', 'en-us', 'english')
  AND `existing`.`id` IS NULL;
UPDATE `event_content` `ec`
  LEFT JOIN `event_content` `existing`
    ON `existing`.`event_message_id` = `ec`.`event_message_id`
   AND `existing`.`language` = 'de'
   AND `existing`.`id` <> `ec`.`id`
SET `ec`.`language` = 'de'
WHERE LOWER(TRIM(`ec`.`language`)) IN ('ger', 'deu', 'de_de', 'de-de', 'german')
  AND `existing`.`id` IS NULL;

--changeset 5.1:4 stripComments:true splitStatements:true endDelimiter:;
-- Global, admin-managed settings that apply to every user (see docs/settings/system-settings.md).
-- 'value' is an opaque JSON string owned by the consumer (first row: 'theme_colors', written by the
-- frontend), so new settings and shape changes need no further schema migrations. 'updated_by' is a
-- plain audit column, deliberately not a foreign key, so deleting a user never breaks a setting.
CREATE TABLE IF NOT EXISTS `system_setting` (
    `name`       VARCHAR(100) NOT NULL,
    `value`      TEXT DEFAULT NULL,
    `updated_at` TIMESTAMP NULL DEFAULT NULL,
    `updated_by` INT DEFAULT NULL,
    PRIMARY KEY (`name`)
);

--changeset 5.1:5 stripComments:true splitStatements:true endDelimiter:;
-- OpenID Connect single sign-on. 'auth_method' is a SQL ENUM, so the new value has to be added
-- explicitly - Hibernate writes it as a string and would otherwise fail on insert.
ALTER TABLE user
  MODIFY COLUMN auth_method ENUM('LDAP', 'BASIC', 'OIDC') NOT NULL DEFAULT 'BASIC';

-- Single-use hand-off between the OIDC callback endpoint (browser navigation) and /oidc/exchange
-- (called by the frontend), which is where the JWT is issued. 'identity' holds the verified claims
-- as JSON, so new claims need no further migrations.
CREATE TABLE IF NOT EXISTS `oidc_login_ticket` (
    `ticket`     VARCHAR(128) NOT NULL,
    `identity`   TEXT DEFAULT NULL,
    `created_at` TIMESTAMP NULL DEFAULT NULL,
    `expires_at` TIMESTAMP NULL DEFAULT NULL,
    `used_at`    TIMESTAMP NULL DEFAULT NULL,
    PRIMARY KEY (`ticket`)
);

--changeset 5.1:6 stripComments:true splitStatements:true endDelimiter:;
-- Links an account to the identity it authenticates with at its identity provider. A login is
-- matched against this pair, so that nobody can take over an account by claiming its email address
-- at the provider - the email fallback is opt-in, see 'weak-matching'. Both columns stay NULL for
-- BASIC and LDAP accounts, and the unique key tolerates that because NULLs count as distinct.
ALTER TABLE user
  ADD COLUMN IF NOT EXISTS oidc_issuer VARCHAR(255) DEFAULT NULL,
  ADD COLUMN IF NOT EXISTS oidc_subject VARCHAR(255) DEFAULT NULL,
  ADD UNIQUE KEY uk_user_oidc_identity (oidc_issuer, oidc_subject);

--changeset 5.1:7 stripComments:true splitStatements:true endDelimiter:;
-- Binds a one-time ticket to the browser that started the login. The frontend sends a nonce to
-- /oidc/authorize and only its hash is kept here, so /oidc/exchange can refuse a ticket that is
-- presented by a browser which did not begin that login. Rows written before this migration carry
-- NULL here and are refused as well.
ALTER TABLE oidc_login_ticket
  ADD COLUMN IF NOT EXISTS client_nonce_hash VARCHAR(64) DEFAULT NULL;

--changeset 5.2:1 stripComments:true splitStatements:true endDelimiter:;
-- User.session is an eager one-to-one resolved by user_id, so the entity model assumes exactly one
-- user_session row per user: with two rows Hibernate rejects every login and every authenticated
-- request of that user (More than one row with the given identifier was found). Nothing in the
-- schema enforced this (only the primary key on session_id and the non-unique FK index on user_id),
-- and two overlapping logins of the same user could insert two rows through
-- SessionServiceImpl.replace. First keep only the most recently accessed row per user (ties broken
-- by the larger session_id), then make one-session-per-user a constraint.
DELETE `dup` FROM `user_session` `dup`
  JOIN `user_session` `keep`
    ON `keep`.`user_id` = `dup`.`user_id`
   AND (`keep`.`last_accessed` > `dup`.`last_accessed`
        OR (`keep`.`last_accessed` = `dup`.`last_accessed` AND `keep`.`session_id` > `dup`.`session_id`));
ALTER TABLE `user_session` ADD UNIQUE KEY IF NOT EXISTS `uk_user_session_user_id` (`user_id`);

--changeset 5.2:2 stripComments:true splitStatements:true endDelimiter:;
-- Make user.username a login identifier that resolves to at most one row. Until now the column was
-- only populated for LDAP users, while every OC (BASIC) user carried NULL or, since the user wizard
-- started sending the field, an empty string. A unique key tolerates any number of NULLs but only
-- one '', so blanks must become NULL before the key exists; UserServiceImpl.save keeps it that way
-- for every later write. An OC username may not contain '@': at login an email-shaped identifier is
-- resolved as an email, so such a username could never sign in and could only block the first login
-- of an LDAP account that authenticates with that address. LDAP usernames are owned by the
-- directory and are left as they are apart from whitespace.
UPDATE `user` SET `username` = TRIM(`username`) WHERE `username` IS NOT NULL;
UPDATE `user` SET `username` = NULL WHERE `username` = '';
UPDATE `user` SET `username` = NULL WHERE `auth_method` <> 'LDAP' AND `username` LIKE '%@%';
-- An OC user that shares a username with an LDAP user gives it up: the LDAP row needs it to log in.
UPDATE `user` `oc`
  JOIN `user` `ldap`
    ON `ldap`.`username` = `oc`.`username`
   AND `ldap`.`auth_method` = 'LDAP'
   SET `oc`.`username` = NULL
 WHERE `oc`.`auth_method` <> 'LDAP';
-- Among the remaining duplicates the oldest row (lowest id) keeps the username.
UPDATE `user` `dup`
  JOIN `user` `keep`
    ON `keep`.`username` = `dup`.`username`
   AND `keep`.`id` < `dup`.`id`
   SET `dup`.`username` = NULL;
ALTER TABLE `user` ADD UNIQUE KEY IF NOT EXISTS `uk_user_username` (`username`);

--changeset 5.2:3 stripComments:true splitStatements:true endDelimiter:;
-- Global variables: named JSON values that workflows, connectors and notifications read through
-- {{global.name}}. 'kind' is CONSTANT, MUTABLE or SCRIPT and never changes. 'value' holds JSON
-- text. 'version' starts at 1 and goes up by one on every saved change: it is the optimistic lock
-- of the edit form (JPA @Version) and the version range of a change log entry. 'owner_user_id' is
-- the creator, who decides who else may use, edit or delete the variable. It is set to NULL when
-- that user is deleted, which leaves the variable to the admins instead of blocking the delete.
-- 'created_by' and 'updated_by' are plain audit columns, deliberately not foreign keys.
CREATE TABLE IF NOT EXISTS `global_variable` (
    `id`            BIGINT NOT NULL AUTO_INCREMENT,
    `name`          VARCHAR(64) NOT NULL,
    `kind`          VARCHAR(16) NOT NULL,
    `value`         LONGTEXT DEFAULT NULL,
    `description`   VARCHAR(512) DEFAULT NULL,
    `secret`        TINYINT(1) NOT NULL DEFAULT 0,
    `scope_type`    VARCHAR(16) NOT NULL,
    `owner_user_id` INT DEFAULT NULL,
    `version`       BIGINT NOT NULL DEFAULT 1,
    `created_at`    TIMESTAMP NULL DEFAULT NULL,
    `created_by`    INT DEFAULT NULL,
    `updated_at`    TIMESTAMP NULL DEFAULT NULL,
    `updated_by`    INT DEFAULT NULL,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_global_variable_name` (`name`),
    CONSTRAINT `fk_global_variable_owner_user` FOREIGN KEY (`owner_user_id`) REFERENCES `user` (`id`) ON DELETE SET NULL
);

--changeset 5.2:4 stripComments:true splitStatements:true endDelimiter:;
-- The workflows that may use a variable whose scope_type is CATEGORIES or WORKFLOWS. 'target_id'
-- is a category id or a connection id according to 'target_type', so it carries no foreign key.
CREATE TABLE IF NOT EXISTS `global_variable_scope` (
    `variable_id` BIGINT NOT NULL,
    `target_type` VARCHAR(16) NOT NULL,
    `target_id`   BIGINT NOT NULL,
    PRIMARY KEY (`variable_id`, `target_type`, `target_id`),
    CONSTRAINT `fk_global_variable_scope_variable` FOREIGN KEY (`variable_id`) REFERENCES `global_variable` (`id`) ON DELETE CASCADE
);

--changeset 5.2:5 stripComments:true splitStatements:true endDelimiter:;
-- What the owner of a variable grants to other users: VIEW_USE, EDIT or DELETE, one row each.
CREATE TABLE IF NOT EXISTS `global_variable_permission` (
    `variable_id` BIGINT NOT NULL,
    `user_id`     INT NOT NULL,
    `permission`  VARCHAR(16) NOT NULL,
    PRIMARY KEY (`variable_id`, `user_id`, `permission`),
    CONSTRAINT `fk_global_variable_permission_variable` FOREIGN KEY (`variable_id`) REFERENCES `global_variable` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_global_variable_permission_user` FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE
);

--changeset 5.2:6 stripComments:true splitStatements:true endDelimiter:;
-- Change log of global variables, written in the transaction of the change itself. 'variable_id'
-- has no foreign key and 'variable_name' is a copy, so the history survives the variable. For a
-- CONFIG or PERMISSIONS change 'old_value' and 'new_value' hold the changed fields as JSON.
CREATE TABLE IF NOT EXISTS `global_variable_change` (
    `id`            BIGINT NOT NULL AUTO_INCREMENT,
    `variable_id`   BIGINT NOT NULL,
    `variable_name` VARCHAR(64) NOT NULL,
    `change_type`   VARCHAR(16) NOT NULL,
    `version_from`  BIGINT DEFAULT NULL,
    `version_to`    BIGINT DEFAULT NULL,
    `old_value`     LONGTEXT DEFAULT NULL,
    `new_value`     LONGTEXT DEFAULT NULL,
    `actor_type`    VARCHAR(16) NOT NULL,
    `user_id`       INT DEFAULT NULL,
    `result`        VARCHAR(16) NOT NULL,
    `reason`        VARCHAR(512) DEFAULT NULL,
    `changed_at`    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    KEY `idx_global_variable_change_variable` (`variable_id`, `changed_at`)
);

--changeset 5.2:7 stripComments:true splitStatements:true endDelimiter:;
-- The GLOBAL_VARIABLE component opens the global variables page and allows creating variables.
-- The admin role gets every permission on it; what a user may do with a single variable is
-- decided by global_variable_permission.
INSERT IGNORE INTO `component` (`name`, `description`) VALUES ('GLOBAL_VARIABLE', 'Global variable description');
INSERT IGNORE INTO `role_has_permission` (`role_id`, `component_id`, `permission_id`)
SELECT `r`.`id`, `c`.`id`, `p`.`id`
  FROM `role` `r`
  JOIN `component` `c` ON `c`.`name` = 'GLOBAL_VARIABLE'
  JOIN `permission` `p`
 WHERE `r`.`name` = 'Admin';

--changeset 5.2:8 stripComments:true splitStatements:true endDelimiter:;
-- Where global variables are used: one row per reference found in a workflow, connector or
-- notification. It is rebuilt whenever the source is saved and answers "used by", which is what
-- blocks deleting or renaming a variable and narrowing its scope. 'source_id' is the id of the
-- workflow, connector or notification according to 'source_type', so it carries no foreign key.
-- 'element_ref' is the index path of the element and 'element_color' the color of a method, so
-- the UI can open the workflow on that element.
CREATE TABLE IF NOT EXISTS `global_variable_usage` (
    `id`            BIGINT NOT NULL AUTO_INCREMENT,
    `variable_id`   BIGINT NOT NULL,
    `source_type`   VARCHAR(16) NOT NULL,
    `source_id`     BIGINT NOT NULL,
    `element_type`  VARCHAR(16) DEFAULT NULL,
    `element_ref`   VARCHAR(255) DEFAULT NULL,
    `element_color` VARCHAR(16) DEFAULT NULL,
    `element_label` VARCHAR(255) DEFAULT NULL,
    `field`         VARCHAR(512) DEFAULT NULL,
    `access`        VARCHAR(16) NOT NULL,
    PRIMARY KEY (`id`),
    KEY `idx_global_variable_usage_variable` (`variable_id`),
    KEY `idx_global_variable_usage_source` (`source_type`, `source_id`),
    CONSTRAINT `fk_global_variable_usage_variable` FOREIGN KEY (`variable_id`) REFERENCES `global_variable` (`id`) ON DELETE CASCADE
);

--changeset 5.2:9 stripComments:true splitStatements:true endDelimiter:;
-- The global variable tables took the character set of the schema, which stores at most three
-- bytes per character. A value, a description or the label of a workflow element that holds a
-- four-byte character, an emoji for example, was refused by the database with error 1366. These
-- tables hold text users type and text copied from workflows, which MongoDB stores in full, so
-- they are converted to utf8mb4. The collation stays case-insensitive: the name of a variable is
-- unique whatever its case.
ALTER TABLE `global_variable` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
ALTER TABLE `global_variable_scope` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
ALTER TABLE `global_variable_permission` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
ALTER TABLE `global_variable_change` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;
ALTER TABLE `global_variable_usage` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci;

--changeset 5.2:10 stripComments:true splitStatements:true endDelimiter:;
--preconditions onFail:MARK_RAN onError:HALT
--precondition-sql-check expectedResult:1 SELECT COUNT(*) > 0 FROM information_schema.COLLATION_CHARACTER_SET_APPLICABILITY WHERE CHARACTER_SET_NAME = 'utf8mb4' AND COLLATION_NAME IN ('utf8mb4_uca1400_ai_ci', 'uca1400_ai_ci')
-- Recent MariaDB versions list the collation as uca1400_ai_ci, which applies to several character
-- sets, and earlier ones as utf8mb4_uca1400_ai_ci; the check accepts both names.
-- utf8mb4_general_ci gives every character outside the Basic Multilingual Plane the same weight,
-- so any emoji equals any other: searching for one found every name or description holding a
-- different one. utf8mb4_uca1400_ai_ci weighs each character on its own and is the collation the
-- schema already uses for utf8mb3; it stays case-insensitive, so the name of a variable is still
-- unique whatever its case. It exists from MariaDB 10.10 on; an older server, the one a
-- distribution ships for example, keeps utf8mb4_general_ci and this changeset is marked as run.
ALTER TABLE `global_variable` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;
ALTER TABLE `global_variable_scope` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;
ALTER TABLE `global_variable_permission` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;
ALTER TABLE `global_variable_change` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;
ALTER TABLE `global_variable_usage` CONVERT TO CHARACTER SET utf8mb4 COLLATE utf8mb4_uca1400_ai_ci;

--changeset 5.2:11 stripComments:true splitStatements:true endDelimiter:;
-- Mutable global variables. 'value' stays what a user saves: for a mutable variable it is the
-- initial value. 'current_value' is the value runs read and write, set to the initial value on
-- creation and on a reset; it is NULL for the other kinds. 'current_revision' goes up by one on
-- every new current value, so a poll can tell a change without the edit form's 'version' moving.
-- 'current_set_at' tells when the current value was set, 'current_set_by_user' the user who reset
-- it and 'current_set_by_execution' the execution that wrote it; at most one of the two is set.
-- Like 'created_by' they are plain audit columns, deliberately not foreign keys. 'busy_policy'
-- (QUEUE or REFUSE) decides what a second start of a workflow using the variable does.
-- 'owner_workflow_id' is the one workflow whose runs may write the variable; it is set to NULL
-- when that workflow is deleted, which leaves the variable without a writer until a user with
-- edit permission picks another one.
ALTER TABLE `global_variable`
    ADD COLUMN IF NOT EXISTS `current_value`            LONGTEXT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `current_revision`         BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS `current_set_at`           TIMESTAMP NULL DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `current_set_by_user`      INT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `current_set_by_execution` BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `busy_policy`              VARCHAR(16) DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `owner_workflow_id`        INT DEFAULT NULL;
ALTER TABLE `global_variable` ADD CONSTRAINT `fk_global_variable_owner_workflow` FOREIGN KEY (`owner_workflow_id`) REFERENCES `connection` (`id`) ON DELETE SET NULL;

--changeset 5.2:12 stripComments:true splitStatements:true endDelimiter:;
-- What runs write to a mutable global variable, in the change log. A RUN_WRITE entry sums up one
-- run: 'old_value' is the current value before the run's first write, 'new_value' the value of
-- its last write and 'write_count' the number of its writes. 'workflow_id' is the owner workflow
-- and 'execution_id' the execution that wrote. The three columns are NULL for a change a user
-- made. Like 'user_id' they are plain audit columns, deliberately not foreign keys, so the
-- history survives the workflow and its executions.
ALTER TABLE `global_variable_change`
    ADD COLUMN IF NOT EXISTS `workflow_id`  BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `execution_id` BIGINT DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `write_count`  INT DEFAULT NULL;

--changeset 5.2:13 stripComments:true splitStatements:true endDelimiter:;
-- OC (BASIC) users no longer need an email: one without it signs in with its username, and
-- UserServiceImpl.save requires one of the two. A missing email must be NULL, because the unique
-- key on user.email tolerates any number of NULLs but only one ''. UserServiceImpl.save stores a
-- blank email as NULL for every write; this brings rows written outside the application in line.
-- Surrounding whitespace of other emails is deliberately left alone: trimming could make two rows
-- collide on the unique key and halt the migration.
UPDATE `user` SET `email` = NULL WHERE TRIM(`email`) = '';

--changeset 5.2:14 stripComments:true splitStatements:true endDelimiter:;
-- A mutable global variable may have several owner workflows, which a user with edit permission
-- picks; a run of any of them may write the variable. One row per variable and owner workflow.
-- Deleting a workflow removes it from the owners of every variable; a variable left without one
-- has no writer until a user picks another. The owner each variable had in 'owner_workflow_id'
-- is copied over. That column is no longer read or written, but it is left in place for now so
-- this changeset removes no data; a later changeset may drop it.
CREATE TABLE IF NOT EXISTS `global_variable_owner_workflow` (
    `variable_id` BIGINT NOT NULL,
    `workflow_id` INT NOT NULL,
    PRIMARY KEY (`variable_id`, `workflow_id`),
    KEY `idx_global_variable_owner_workflow_workflow` (`workflow_id`),
    CONSTRAINT `fk_global_variable_owner_workflow_variable` FOREIGN KEY (`variable_id`) REFERENCES `global_variable` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_global_variable_owner_workflow_connection` FOREIGN KEY (`workflow_id`) REFERENCES `connection` (`id`) ON DELETE CASCADE
);
INSERT IGNORE INTO `global_variable_owner_workflow` (`variable_id`, `workflow_id`)
SELECT `id`, `owner_workflow_id`
  FROM `global_variable`
 WHERE `kind` = 'MUTABLE' AND `owner_workflow_id` IS NOT NULL;

--changeset 5.2:15 stripComments:true splitStatements:true endDelimiter:;
-- An admin can issue a one-time set-password link for an OC user; it is stored here like a token
-- of the self-service password reset. 'purpose' tells the two apart, so admin links do not count
-- towards the self-service lockout; every existing row is a self-service token. 'expires_at' is
-- fixed when a token is issued, because the two kinds live for different times; it is NULL for
-- rows written before this changeset, whose expiry is still derived from 'created_at'.
-- 'created_by' is the admin who issued a link, NULL for a self-service token; like other
-- 'created_by' columns it is a plain audit column, deliberately not a foreign key.
ALTER TABLE `password_reset_token`
    ADD COLUMN IF NOT EXISTS `purpose`    VARCHAR(16) NOT NULL DEFAULT 'SELF_SERVICE',
    ADD COLUMN IF NOT EXISTS `expires_at` TIMESTAMP NULL DEFAULT NULL,
    ADD COLUMN IF NOT EXISTS `created_by` INT DEFAULT NULL;
