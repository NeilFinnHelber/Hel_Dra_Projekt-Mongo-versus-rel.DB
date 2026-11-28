package at.spengergasse.sj2526pos1javaseed.Commands;

import at.spengergasse.sj2526pos1javaseed.Domain.Permission;
import at.spengergasse.sj2526pos1javaseed.richtypes.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;

/**
 * anlegen / ändern eines kunden
 * nickname, permission und adresse sind optional (null = generiert bzw. leer / unverändert)
 */
@Builder
public record CreateCustomerCommand(
        @NotBlank String firstName,
        @NotBlank String lastName,
        @NotNull Email email,
        String nickname,
        Permission permission,
        String street,
        String city,
        String zipCode,
        String country
) {
    /** nur die pflichtfelder (wie bisher) */
    public CreateCustomerCommand(String firstName, String lastName, Email email) {
        this(firstName, lastName, email, null, null, null, null, null, null);
    }

    public boolean hasAddress() {
        return street != null || city != null || zipCode != null || country != null;
    }
}
