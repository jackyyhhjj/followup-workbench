CREATE TABLE workbench_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(16) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_workbench_user_username UNIQUE (username),
    CONSTRAINT chk_workbench_user_role CHECK (role IN ('PATIENT', 'DOCTOR', 'ADMIN'))
);

CREATE TABLE care_assignment (
    patient_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    PRIMARY KEY (patient_id, doctor_id),
    CONSTRAINT fk_assignment_patient FOREIGN KEY (patient_id) REFERENCES workbench_user(id),
    CONSTRAINT fk_assignment_doctor FOREIGN KEY (doctor_id) REFERENCES workbench_user(id),
    CONSTRAINT chk_assignment_users CHECK (patient_id <> doctor_id)
);

CREATE INDEX idx_care_assignment_doctor ON care_assignment (doctor_id, patient_id);

CREATE TABLE follow_up (
    id BIGINT NOT NULL AUTO_INCREMENT,
    patient_id BIGINT NOT NULL,
    doctor_id BIGINT NOT NULL,
    topic VARCHAR(120) NOT NULL,
    due_date DATE NOT NULL,
    status VARCHAR(16) NOT NULL,
    version INT NOT NULL DEFAULT 0,
    patient_note VARCHAR(500),
    doctor_note VARCHAR(500),
    PRIMARY KEY (id),
    CONSTRAINT fk_follow_up_assignment FOREIGN KEY (patient_id, doctor_id)
        REFERENCES care_assignment (patient_id, doctor_id),
    CONSTRAINT chk_follow_up_notes CHECK (
        (status = 'SCHEDULED' AND patient_note IS NULL AND doctor_note IS NULL) OR
        (status = 'SUBMITTED' AND patient_note IS NOT NULL AND doctor_note IS NULL) OR
        (status = 'COMPLETED' AND patient_note IS NOT NULL AND doctor_note IS NOT NULL)
    ),
    CONSTRAINT chk_follow_up_version CHECK (version >= 0)
);

CREATE INDEX idx_follow_up_doctor_due ON follow_up (doctor_id, due_date, id);
CREATE INDEX idx_follow_up_patient_due ON follow_up (patient_id, due_date, id);

CREATE TABLE follow_up_audit (
    id BIGINT NOT NULL AUTO_INCREMENT,
    follow_up_id BIGINT NOT NULL,
    actor_id BIGINT NOT NULL,
    action VARCHAR(24) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_audit_follow_up FOREIGN KEY (follow_up_id) REFERENCES follow_up(id),
    CONSTRAINT fk_audit_actor FOREIGN KEY (actor_id) REFERENCES workbench_user(id),
    CONSTRAINT uq_audit_one_event_per_action UNIQUE (follow_up_id, action),
    CONSTRAINT chk_audit_action CHECK (action IN ('CREATED', 'SUBMITTED', 'COMPLETED'))
);
