package ua.obs.corporate.web.response;

import java.util.List;

/** kind is SOLE_PROPRIETOR, LIMITED_LIABILITY, JOINT_STOCK or OTHER_LEGAL_ENTITY. */
public record BankClientDetailsResponse(String kind, String legalName, String shortName, IdentifierResponse identifier,
                                        BankReferenceResponse bankReference, boolean resident, String bankTypeCode,
                                        String email, String phone, StateRegistrationResponse registration,
                                        TaxationResponse taxation, AddressResponse legalAddress, AddressResponse postalAddress,
                                        EconomicActivityResponse primaryActivity, List<EconomicActivityResponse> additionalActivities) { }
