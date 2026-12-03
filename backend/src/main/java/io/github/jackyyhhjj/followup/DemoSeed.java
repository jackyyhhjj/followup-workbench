package io.github.jackyyhhjj.followup;

import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("demo")
class DemoSeed implements ApplicationRunner {
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final WorkflowService workflow;
    private final String password;

    DemoSeed(JdbcClient jdbc, PasswordEncoder encoder, WorkflowService workflow,
             @Value("${DEMO_PASSWORD:demo-local}") String password) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.workflow = workflow;
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments arguments) {
        if (jdbc.sql("SELECT COUNT(*) FROM workbench_user").query(Long.class).single() > 0) {
            return;
        }

        Actor patient1 = user(1, "patient1", "林安（示例）", Actor.Role.PATIENT);
        Actor patient2 = user(2, "patient2", "陈怡（示例）", Actor.Role.PATIENT);
        Actor doctor1 = user(3, "doctor1", "周医生（示例）", Actor.Role.DOCTOR);
        Actor doctor2 = user(4, "doctor2", "李医生（示例）", Actor.Role.DOCTOR);
        user(5, "admin", "审计员（示例）", Actor.Role.ADMIN);
        assign(patient1, doctor1);
        assign(patient2, doctor2);

        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        workflow.create(doctor1, patient1.id(), "本周随访反馈", today.plusDays(3));
        var submitted = workflow.create(doctor1, patient1.id(), "前次记录核对", today.minusDays(1));
        workflow.submit(patient1, submitted.id(), submitted.version(), "已核对演示目录，补记了上次提交的日期。");
        var scheduled = workflow.create(doctor1, patient1.id(), "月度随访回访", today.minusDays(7));
        var completed = workflow.submit(patient1, scheduled.id(), scheduled.version(), "已确认演示回访时间。");
        workflow.complete(doctor1, completed.id(), completed.version(), "已核对时间并归档本次记录。");
        workflow.create(doctor2, patient2.id(), "首次随访预约", today.plusDays(6));
    }

    private Actor user(long id, String username, String name, Actor.Role role) {
        String hash = encoder.encode(password);
        jdbc.sql("""
                INSERT INTO workbench_user (id, username, display_name, password_hash, role)
                VALUES (:id, :username, :name, :hash, :role)
                """).param("id", id).param("username", username).param("name", name)
                .param("hash", hash).param("role", role.name()).update();
        return new Actor(id, username, name, hash, role);
    }

    private void assign(Actor patient, Actor doctor) {
        jdbc.sql("INSERT INTO care_assignment (patient_id, doctor_id) VALUES (:patient, :doctor)")
                .param("patient", patient.id()).param("doctor", doctor.id()).update();
    }
}
