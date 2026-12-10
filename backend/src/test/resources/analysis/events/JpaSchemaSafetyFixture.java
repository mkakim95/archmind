package fixtures;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

@Entity
@Table(name = "secondary_owner", schema = "app")
@SecondaryTable(name = "secondary_owner_details", schema = "app")
class SecondaryMappedEntity {
    @Id
    @Column(name = "id")
    Long id;

    @Column(name = "description", table = "secondary_owner_details")
    String description;

    @ManyToOne
    @JoinColumn(name = "owner_id", table = "secondary_owner_details")
    OwnerEntity owner;
}

@Entity
@Table(name = "method_property", schema = "app")
class MethodPropertyAccessEntity {
    private Long id;

    @Column(name = "field_annotation_is_ignored")
    String ignoredFieldMapping;

    @Id
    @Column(name = "id")
    Long getId() {
        return id;
    }
}

@MappedSuperclass
@Access(AccessType.PROPERTY)
abstract class PropertyIdBase {
    private Long id;

    @Id
    Long getId() {
        return id;
    }
}

@Entity
@Table(name = "explicit_property", schema = "app")
@Access(AccessType.PROPERTY)
class ExplicitPropertyAccessEntity extends PropertyIdBase {
    @Column(name = "field_annotation_is_ignored")
    String ignoredFieldMapping;
}

@Entity
@Table(name = "inherited_property", schema = "app")
class InheritedPropertyAccessEntity extends PropertyIdBase {
    @Column(name = "inherited_strategy_is_unknown")
    String ignoredFieldMapping;
}

@Entity
@Table(name = "inherited_explicit_field", schema = "app")
@Access(AccessType.FIELD)
class ExplicitInheritedFieldAccessEntity extends PropertyIdBase {
    @Column(name = "confirmed_field")
    String confirmedField;
}
