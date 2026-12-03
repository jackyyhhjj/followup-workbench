package io.github.jackyyhhjj.followup;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class WorkflowService {
    enum Status { SCHEDULED, SUBMITTED, COMPLETED }

    record Event(long id, String action, String actorName, Instant createdAt) {}
    record Patient(long id, String name) {}
    record FollowUp(long id, long patientId, String patientName, String doctorName, String topic,
                    LocalDate dueDate, Status status, int version, String patientNote, String doctorNote,
                    List<Event> events) {
        FollowUp withEvents(List<Event> history) {
            return new FollowUp(id, patientId, patientName, doctorName, topic, dueDate, status, version,
                    patientNote, doctorNote, history);
        }
    }

    private static final String RECORDS = """
            SELECT f.id, f.patient_id, p.display_name AS patient_name, d.display_name AS doctor_name,
                   f.topic, f.due_date, f.status, f.version, f.patient_note, f.doctor_note
            FROM follow_up f
            JOIN workbench_user p ON f.patient_id = p.id
            JOIN workbench_user d ON f.doctor_id = d.id
            """;
    private static final RowMapper<FollowUp> RECORD_MAPPER = (row, index) -> new FollowUp(
            row.getLong("id"), row.getLong("patient_id"), row.getString("patient_name"),
            row.getString("doctor_name"), row.getString("topic"), row.getObject("due_date", LocalDate.class),
            Status.valueOf(row.getString("status")), row.getInt("version"), row.getString("patient_note"),
            row.getString("doctor_note"), List.of());

    private final JdbcClient jdbc;
    private final NamedParameterJdbcTemplate statements;

    WorkflowService(JdbcClient jdbc, NamedParameterJdbcTemplate statements) {
        this.jdbc = jdbc;
        this.statements = statements;
    }

    @Transactional(readOnly = true)
    public List<FollowUp> list(Actor actor) {
        return jdbc.sql(RECORDS + " WHERE " + scope(actor) + " ORDER BY f.due_date, f.id")
                .params(scopeParameters(actor)).query(RECORD_MAPPER).list();
    }

    @Transactional(readOnly = true)
    public List<Patient> patients(Actor doctor) {
        requireRole(doctor, Actor.Role.DOCTOR);
        return jdbc.sql("""
                SELECT u.id, u.display_name FROM care_assignment a
                JOIN workbench_user u ON a.patient_id = u.id
                WHERE a.doctor_id = :doctor AND u.role = 'PATIENT'
                ORDER BY u.display_name, u.id
                """).param("doctor", doctor.id())
                .query((row, index) -> new Patient(row.getLong("id"), row.getString("display_name"))).list();
    }

    @Transactional(readOnly = true)
    public FollowUp detail(Actor actor, long id) {
        return loadDetail(actor, id);
    }

    @Transactional
    public FollowUp create(Actor doctor, long patientId, String topic, LocalDate dueDate) {
        requireRole(doctor, Actor.Role.DOCTOR);
        boolean assigned = jdbc.sql("""
                SELECT COUNT(*) FROM care_assignment a
                JOIN workbench_user p ON a.patient_id = p.id
                WHERE a.doctor_id = :doctor AND a.patient_id = :patient AND p.role = 'PATIENT'
                """).param("doctor", doctor.id()).param("patient", patientId).query(Long.class).single() != 0;
        if (!assigned) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到此医生能随访的患者。");
        }

        var key = new GeneratedKeyHolder();
        var parameters = new MapSqlParameterSource()
                .addValue("patient", patientId)
                .addValue("doctor", doctor.id())
                .addValue("topic", topic.strip())
                .addValue("dueDate", Date.valueOf(dueDate));
        statements.update("""
                INSERT INTO follow_up (patient_id, doctor_id, topic, due_date, status)
                VALUES (:patient, :doctor, :topic, :dueDate, 'SCHEDULED')
                """, parameters, key, new String[]{"id"});
        long id = key.getKey().longValue();
        audit(id, doctor.id(), "CREATED");
        return loadDetail(doctor, id);
    }

    @Transactional
    public FollowUp submit(Actor patient, long id, int version, String note) {
        requireRole(patient, Actor.Role.PATIENT);
        loadRecord(patient, id);
        int updated = jdbc.sql("""
                UPDATE follow_up SET status = 'SUBMITTED', patient_note = :note, version = version + 1
                WHERE id = :id AND patient_id = :actor AND status = 'SCHEDULED' AND version = :version
                """).param("note", note.strip()).param("id", id).param("actor", patient.id())
                .param("version", version).update();
        return finishTransition(patient, id, updated, "SUBMITTED");
    }

    @Transactional
    public FollowUp complete(Actor doctor, long id, int version, String note) {
        requireRole(doctor, Actor.Role.DOCTOR);
        loadRecord(doctor, id);
        int updated = jdbc.sql("""
                UPDATE follow_up SET status = 'COMPLETED', doctor_note = :note, version = version + 1
                WHERE id = :id AND doctor_id = :actor AND status = 'SUBMITTED' AND version = :version
                """).param("note", note.strip()).param("id", id).param("actor", doctor.id())
                .param("version", version).update();
        return finishTransition(doctor, id, updated, "COMPLETED");
    }

    private FollowUp finishTransition(Actor actor, long id, int updated, String action) {
        if (updated != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "随访状态或版本已变化，请刷新后再试。");
        }
        audit(id, actor.id(), action);
        return loadDetail(actor, id);
    }

    private FollowUp loadDetail(Actor actor, long id) {
        FollowUp item = loadRecord(actor, id);
        List<Event> events = jdbc.sql("""
                SELECT a.id, a.action, a.created_at, u.display_name
                FROM follow_up_audit a JOIN workbench_user u ON a.actor_id = u.id
                WHERE a.follow_up_id = :id ORDER BY a.id
                """).param("id", id)
                .query((row, index) -> new Event(row.getLong("id"), row.getString("action"),
                        row.getString("display_name"), row.getTimestamp("created_at").toInstant()))
                .list();
        return item.withEvents(events);
    }

    private FollowUp loadRecord(Actor actor, long id) {
        return jdbc.sql(RECORDS + " WHERE f.id = :id AND " + scope(actor))
                .params(scopeParameters(actor)).param("id", id).query(RECORD_MAPPER).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到此随访。"));
    }

    private static Map<String, Long> scopeParameters(Actor actor) {
        return actor.role() == Actor.Role.ADMIN ? Map.of() : Map.of("actor", actor.id());
    }

    private static String scope(Actor actor) {
        return switch (actor.role()) {
            case PATIENT -> "f.patient_id = :actor";
            case DOCTOR -> "f.doctor_id = :actor";
            case ADMIN -> "1 = 1";
        };
    }

    private static void requireRole(Actor actor, Actor.Role role) {
        if (actor.role() != role) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前角色无权执行此操作。");
        }
    }

    private void audit(long id, long actorId, String action) {
        jdbc.sql("""
                INSERT INTO follow_up_audit (follow_up_id, actor_id, action)
                VALUES (:id, :actor, :action)
                """).param("id", id).param("actor", actorId).param("action", action).update();
    }
}
