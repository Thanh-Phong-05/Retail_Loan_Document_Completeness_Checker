package com.example.retail_loan_document_completeness_checker.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;

public final class ExceptionGovernanceDtos {

    private ExceptionGovernanceDtos() {}

    public record CreateExceptionRequest(
            Integer dossierVersion,
            @NotBlank @Size(max = 60) String exceptionType,
            @NotBlank @Size(max = 1000) String justification
    ) {}

    public record DecideExceptionRequest(
            @NotBlank String decision,
            @Size(max = 1000) String comment
    ) {}

    public record ExceptionRequestDto(
            String exceptionId,
            String applicationId,
            int dossierVersion,
            String lenderId,
            String exceptionType,
            String justification,
            String status,
            String makerUserId,
            String makerRole,
            Instant makerSubmittedAt,
            String checkerUserId,
            String checkerRole,
            String checkerComment,
            Instant checkerDecidedAt,
            String snapshotSha256,
            String camundaVariableSent
    ) {}

    public record DecisionHistoryDto(
            String decisionId,
            String applicationId,
            int dossierVersion,
            String lenderId,
            String decisionType,
            String actorId,
            String actorRole,
            String reasonCode,
            String comment,
            String snapshotSha256,
            String camundaVariableSent,
            Instant createdAt
    ) {}
}