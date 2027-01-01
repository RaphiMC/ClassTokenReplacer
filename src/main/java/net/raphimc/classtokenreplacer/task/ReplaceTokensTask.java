/*
 * This file is part of ClassTokenReplacer - https://github.com/RaphiMC/ClassTokenReplacer
 * Copyright (C) 2023-2027 RK_01/RaphiMC and contributors
 *
 * SPDX-License-Identifier: LGPL-3.0-or-later
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package net.raphimc.classtokenreplacer.task;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SkipWhenEmpty;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodNode;

import javax.inject.Inject;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

@CacheableTask
public abstract class ReplaceTokensTask extends DefaultTask {

    @InputFiles
    @SkipWhenEmpty
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getClassesDirs();

    @Input
    public abstract MapProperty<String, String> getProperties();

    @Input
    public abstract Property<Boolean> getReplaceInPlace();

    @OutputDirectory
    public abstract DirectoryProperty getOutputDir();

    @Inject
    public ReplaceTokensTask(final ObjectFactory objects) {
        this.getProperties().convention(objects.mapProperty(String.class, String.class));
        this.getReplaceInPlace().convention(false);

        this.getOutputs().doNotCacheIf("replaceInPlace is enabled", task -> this.getReplaceInPlace().get());
        this.getOutputs().upToDateWhen(task -> !this.getReplaceInPlace().get());
    }

    @TaskAction
    public void run() throws IOException {
        final Path outputDir = !this.getReplaceInPlace().get() ? this.getOutputDir().get().getAsFile().toPath() : null;

        for (File classesDir : this.getClassesDirs()) {
            if (!classesDir.isDirectory()) {
                continue;
            }
            final Path root = classesDir.toPath();

            try (Stream<Path> stream = Files.walk(root)) {
                stream.forEach(sourcePath -> {
                    try {
                        final String relative = root.relativize(sourcePath).toString();
                        if (!relative.endsWith(".class")) {
                            return;
                        }
                        final byte[] bytecode = Files.readAllBytes(sourcePath);
                        final ClassNode classNode = new ClassNode();
                        new ClassReader(bytecode).accept(classNode, 0);
                        final AtomicBoolean hasReplacements = new AtomicBoolean(false);

                        this.handleAnnotations(classNode.visibleAnnotations, hasReplacements);
                        this.handleAnnotations(classNode.invisibleAnnotations, hasReplacements);

                        for (MethodNode methodNode : classNode.methods) {
                            for (AbstractInsnNode insn : methodNode.instructions) {
                                if (insn instanceof LdcInsnNode) {
                                    final LdcInsnNode ldcInsnNode = (LdcInsnNode) insn;
                                    if (ldcInsnNode.cst instanceof String) {
                                        ldcInsnNode.cst = this.replaceTokens((String) ldcInsnNode.cst, hasReplacements);
                                    }
                                } else if (insn instanceof InvokeDynamicInsnNode) {
                                    final InvokeDynamicInsnNode invokeDynamicInsnNode = (InvokeDynamicInsnNode) insn;
                                    if (invokeDynamicInsnNode.bsm.getOwner().equals("java/lang/invoke/StringConcatFactory") && invokeDynamicInsnNode.bsm.getName().equals("makeConcatWithConstants")) {
                                        for (int i = 0; i < invokeDynamicInsnNode.bsmArgs.length; i++) {
                                            if (invokeDynamicInsnNode.bsmArgs[i] instanceof String) {
                                                invokeDynamicInsnNode.bsmArgs[i] = this.replaceTokens((String) invokeDynamicInsnNode.bsmArgs[i], hasReplacements);
                                            }
                                        }
                                    }
                                }
                            }
                            this.handleAnnotations(methodNode.visibleAnnotations, hasReplacements);
                            this.handleAnnotations(methodNode.invisibleAnnotations, hasReplacements);
                        }

                        for (FieldNode fieldNode : classNode.fields) {
                            if (fieldNode.value instanceof String) {
                                fieldNode.value = this.replaceTokens((String) fieldNode.value, hasReplacements);
                            }
                            this.handleAnnotations(fieldNode.visibleAnnotations, hasReplacements);
                            this.handleAnnotations(fieldNode.invisibleAnnotations, hasReplacements);
                        }

                        if (hasReplacements.get()) {
                            final ClassWriter writer = new ClassWriter(0);
                            classNode.accept(writer);
                            final byte[] result = writer.toByteArray();
                            if (outputDir != null) {
                                final Path targetPath = outputDir.resolve(relative);
                                Files.createDirectories(targetPath.getParent());
                                Files.write(targetPath, result);
                            } else {
                                Files.write(sourcePath, result);
                            }
                        }
                    } catch (final IOException e) {
                        throw new UncheckedIOException(e);
                    }
                });
            }
        }
    }

    public void property(final String property, final String value) {
        this.getProperties().put(property, value);
    }

    public void property(final String property, final Object value) {
        this.getProperties().put(property, value.toString());
    }

    public void property(final String property, final Provider<?> value) {
        this.getProperties().put(property, value.map(Object::toString));
    }

    private void handleAnnotations(final List<AnnotationNode> annotations, final AtomicBoolean hasReplacements) {
        if (annotations == null) {
            return;
        }

        for (AnnotationNode annotationNode : annotations) {
            this.handleAnnotation(annotationNode, hasReplacements);
        }
    }

    private void handleAnnotation(final AnnotationNode annotationNode, final AtomicBoolean hasReplacements) {
        if (annotationNode.values == null) {
            return;
        }

        for (int i = 1; i < annotationNode.values.size(); i += 2) {
            final Object value = annotationNode.values.get(i);
            if (value instanceof String) {
                annotationNode.values.set(i, this.replaceTokens((String) value, hasReplacements));
            } else if (value instanceof List) {
                final List<Object> list = (List<Object>) value;
                for (int j = 0; j < list.size(); j++) {
                    final Object item = list.get(j);
                    if (item instanceof String) {
                        list.set(j, this.replaceTokens((String) item, hasReplacements));
                    } else if (item instanceof AnnotationNode) {
                        this.handleAnnotation((AnnotationNode) item, hasReplacements);
                    }
                }
            } else if (value instanceof AnnotationNode) {
                this.handleAnnotation((AnnotationNode) value, hasReplacements);
            }
        }
    }

    private String replaceTokens(String str, final AtomicBoolean hasReplacements) {
        final String original = str;
        for (Map.Entry<String, String> entry : this.getProperties().get().entrySet()) {
            str = str.replace(entry.getKey(), entry.getValue());
            if (!original.equals(str)) {
                hasReplacements.set(true);
            }
        }
        return str;
    }

}
