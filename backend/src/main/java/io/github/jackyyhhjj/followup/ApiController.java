package io.github.jackyyhhjj.followup;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
class ApiController {
    record CurrentActor(String username, String displayName, Actor.Role role) {}
    record CreateTask(@NotNull(message = "请选择患者。") @Positive(message = "患者编号无效。") Long patientId,
                      @NotBlank(message = "请输入随访主题。") @Size(max = 120, message = "随访主题最多 120 字。") String topic,
                      @NotNull(message = "请选择截止日期。") LocalDate dueDate) {}
    record SubmitNote(@NotBlank(message = "请输入备注。") @Size(max = 500, message = "备注最多 500 字。") String note,
                      @NotNull(message = "缺少随访版本。") @PositiveOrZero(message = "随访版本无效。") Integer version) {}

    private final WorkflowService workflow;

    ApiController(WorkflowService workflow) {
        this.workflow = workflow;
    }

    @GetMapping("/me")
    CurrentActor me(@AuthenticationPrincipal Actor actor) {
        return new CurrentActor(actor.username(), actor.displayName(), actor.role());
    }

    @GetMapping("/patients")
    List<WorkflowService.Patient> patients(@AuthenticationPrincipal Actor doctor) {
        return workflow.patients(doctor);
    }

    @GetMapping("/follow-ups")
    List<WorkflowService.FollowUp> list(@AuthenticationPrincipal Actor actor) {
        return workflow.list(actor);
    }

    @GetMapping("/follow-ups/{id}")
    WorkflowService.FollowUp detail(@AuthenticationPrincipal Actor actor, @PathVariable long id) {
        return workflow.detail(actor, id);
    }

    @PostMapping(value = "/follow-ups", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    WorkflowService.FollowUp create(@AuthenticationPrincipal Actor doctor, @Valid @RequestBody CreateTask task) {
        return workflow.create(doctor, task.patientId(), task.topic(), task.dueDate());
    }

    @PostMapping(value = "/follow-ups/{id}/submit", consumes = MediaType.APPLICATION_JSON_VALUE)
    WorkflowService.FollowUp submit(@AuthenticationPrincipal Actor patient, @PathVariable long id,
                                    @Valid @RequestBody SubmitNote form) {
        return workflow.submit(patient, id, form.version(), form.note());
    }

    @PostMapping(value = "/follow-ups/{id}/complete", consumes = MediaType.APPLICATION_JSON_VALUE)
    WorkflowService.FollowUp complete(@AuthenticationPrincipal Actor doctor, @PathVariable long id,
                                      @Valid @RequestBody SubmitNote form) {
        return workflow.complete(doctor, id, form.version(), form.note());
    }
}
