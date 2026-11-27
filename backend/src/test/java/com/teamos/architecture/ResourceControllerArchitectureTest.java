package com.teamos.architecture;

import com.teamos.activity.repository.ActivityEventRepository;
import com.teamos.activity.service.ActivityService;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.organization.service.OrganizationService;
import com.teamos.project.repository.ProjectRepository;
import com.teamos.project.service.ProjectService;
import com.teamos.task.repository.TaskRepository;
import com.teamos.task.service.TaskService;
import com.teamos.workspace.repository.WorkspaceRepository;
import com.teamos.workspace.service.WorkspaceService;
import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.Entity;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.RequestMapping;

import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceControllerArchitectureTest {

    private static final JavaClasses APPLICATION_CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages("com.teamos");

    private static final List<ResourceModule> RESOURCE_MODULES = List.of(
            new ResourceModule(
                    "com.teamos.activity",
                    ActivityService.class,
                    ActivityEventRepository.class
            ),
            new ResourceModule(
                    "com.teamos.organization",
                    OrganizationService.class,
                    OrganizationRepository.class
            ),
            new ResourceModule("com.teamos.workspace", WorkspaceService.class, WorkspaceRepository.class),
            new ResourceModule("com.teamos.project", ProjectService.class, ProjectRepository.class),
            new ResourceModule("com.teamos.task", TaskService.class, TaskRepository.class)
    );

    @Test
    void resourceControllersMustUseTheirServiceAndNotExposeEntities() {
        List<String> violations = new ArrayList<>();

        for (JavaClass candidate : APPLICATION_CLASSES) {
            if (!isController(candidate)) {
                continue;
            }
            String controllerName = candidate.getName();
            for (ResourceModule module : RESOURCE_MODULES) {
                if (isResourceController(candidate, module)) {
                    if (!hasDependencyOn(candidate, module.service().getName())) {
                        violations.add(controllerName + " must depend on "
                                + module.service().getSimpleName());
                    }
                }
            }

            for (Dependency dependency : candidate.getDirectDependenciesFromSelf()) {
                String targetPackage = dependency.getTargetClass().getPackageName();
                if (targetPackage.contains(".repository")
                        || RESOURCE_MODULES.stream()
                        .anyMatch(resourceModule ->
                                dependency.getTargetClass().getName()
                                        .equals(resourceModule.repository().getName()))) {
                    violations.add(controllerName + " must not depend on repository "
                            + dependency.getTargetClass().getName());
                }
            }

            for (java.lang.reflect.Method method : candidate.reflect().getMethods()) {
                if (AnnotatedElementUtils.hasAnnotation(method, RequestMapping.class)
                        && exposesEntity(method.getGenericReturnType(), new HashSet<>())) {
                    violations.add(controllerName + "#" + method.getName()
                            + " must not return a JPA entity");
                }
            }
        }

        assertTrue(violations.isEmpty(), String.join(System.lineSeparator(), violations));
    }

    @Test
    void resourceServicesMustDependOnMembershipAuthorizationService() {
        List<String> violations = new ArrayList<>();

        for (ResourceModule module : RESOURCE_MODULES) {
            JavaClass service = APPLICATION_CLASSES.get(module.service().getName());
            if (service == null || !hasDependencyOn(service, MembershipAuthorizationService.class.getName())) {
                violations.add(module.service().getSimpleName()
                        + " must depend on MembershipAuthorizationService");
            }
        }

        assertTrue(
                violations.isEmpty(),
                "Tenant authorization must remain in the resource service layer: "
                        + String.join(System.lineSeparator(), violations)
        );
    }

    private static boolean isInModule(JavaClass candidate, ResourceModule module) {
        return candidate.getPackageName().equals(module.packageName())
                || candidate.getPackageName().startsWith(module.packageName() + ".");
    }

    private static boolean isResourceController(JavaClass candidate, ResourceModule module) {
        String moduleName = module.packageName()
                .substring(module.packageName().lastIndexOf('.') + 1);
        return isInModule(candidate, module)
                || candidate.getSimpleName().toLowerCase(Locale.ROOT).contains(moduleName)
                || hasDependencyOn(candidate, module.service().getName())
                || hasDependencyOn(candidate, module.repository().getName())
                || candidate.getDirectDependenciesFromSelf().stream()
                .map(Dependency::getTargetClass)
                .anyMatch(target -> target.getPackageName()
                        .startsWith(module.packageName() + ".service.")
                        || target.getPackageName()
                        .startsWith(module.packageName() + ".repository."));
    }

    private static boolean isController(JavaClass candidate) {
        Class<?> controllerType = candidate.reflect();
        return controllerType.getSimpleName().endsWith("Controller")
                || AnnotatedElementUtils.hasAnnotation(controllerType, Controller.class);
    }

    private static boolean hasDependencyOn(JavaClass source, String targetClassName) {
        return source.getDirectDependenciesFromSelf().stream()
                .map(Dependency::getTargetClass)
                .anyMatch(target -> target.getName().equals(targetClassName));
    }

    private static boolean exposesEntity(Type type, Set<Type> visited) {
        if (!visited.add(type)) {
            return false;
        }
        if (type instanceof Class<?> rawType) {
            return rawType.isAnnotationPresent(Entity.class)
                    || rawType.isArray() && exposesEntity(rawType.getComponentType(), visited);
        }
        if (type instanceof ParameterizedType parameterizedType) {
            if (exposesEntity(parameterizedType.getRawType(), visited)) {
                return true;
            }
            for (Type argument : parameterizedType.getActualTypeArguments()) {
                if (exposesEntity(argument, visited)) {
                    return true;
                }
            }
            return false;
        }
        if (type instanceof GenericArrayType arrayType) {
            return exposesEntity(arrayType.getGenericComponentType(), visited);
        }
        if (type instanceof WildcardType wildcardType) {
            for (Type bound : wildcardType.getUpperBounds()) {
                if (exposesEntity(bound, visited)) {
                    return true;
                }
            }
            for (Type bound : wildcardType.getLowerBounds()) {
                if (exposesEntity(bound, visited)) {
                    return true;
                }
            }
            return false;
        }
        if (type instanceof TypeVariable<?> typeVariable) {
            for (Type bound : typeVariable.getBounds()) {
                if (exposesEntity(bound, visited)) {
                    return true;
                }
            }
        }
        return false;
    }

    private record ResourceModule(String packageName, Class<?> service, Class<?> repository) {
    }
}
