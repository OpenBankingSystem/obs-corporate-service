package ua.obs.corporate.web.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

/** Editable details only: kind, identifier and bank reference are rejected as unknown fields. */
public record ClientDetailsRequest(@NotBlank @Size(max = 255) String legalName, @Size(max = 255) String shortName,
                                   @NotNull Boolean resident, @Size(max = 32) String bankTypeCode,
                                   @Email @Size(max = 255) String email,
                                   @Size(max = 32) String phone, @Valid StateRegistrationRequest registration,
                                   @Valid TaxationRequest taxation,
                                   @Valid AddressRequest legalAddress, @Valid AddressRequest postalAddress,
                                   @Valid EconomicActivityRequest primaryActivity,
                                   @NotNull @Size(max = 100) List<@NotNull @Valid EconomicActivityRequest> additionalActivities) { }
