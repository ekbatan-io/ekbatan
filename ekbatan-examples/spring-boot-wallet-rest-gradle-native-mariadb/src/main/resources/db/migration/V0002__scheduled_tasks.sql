-- db-scheduler's required table for MariaDB, with the DATETIME(6) time columns of db-scheduler's
-- current schema:
-- https://github.com/kagkarlsson/db-scheduler/blob/master/db-scheduler/src/test/resources/mariadb_tables.sql
-- They hold UTC: Ekbatan binds db-scheduler's times in UTC on MySQL and MariaDB. Not TIMESTAMP(6):
-- it ends in 2106 (in January 2038 before MariaDB 11.5) and refuses the year 2500 that db-scheduler
-- writes as "never".
create table scheduled_tasks (
    task_name VARCHAR(100) NOT NULL,
    task_instance VARCHAR(100) NOT NULL,
    task_data BLOB,
    execution_time DATETIME(6) NOT NULL,
    picked BOOLEAN NOT NULL,
    picked_by VARCHAR(50),
    last_success DATETIME(6) NULL,
    last_failure DATETIME(6) NULL,
    consecutive_failures INT,
    last_heartbeat DATETIME(6) NULL,
    version BIGINT NOT NULL,
    priority SMALLINT,
    PRIMARY KEY (task_name, task_instance),
    INDEX execution_time_idx (execution_time),
    INDEX last_heartbeat_idx (last_heartbeat),
    INDEX priority_execution_time_idx (priority, execution_time)
);
