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
package net.raphimc.classtokenreplacer;

import net.raphimc.classtokenreplacer.extension.ClassTokenReplacerExtension;
import net.raphimc.classtokenreplacer.extension.ClassTokenReplacerExtensionImpl;
import net.raphimc.classtokenreplacer.task.ReplaceTokensTask;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.Directory;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.jvm.tasks.Jar;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class ClassTokenReplacerPlugin implements Plugin<Project> {

    @Override
    public void apply(final Project project) {
        final SourceSetContainer sourceSets = project.getExtensions().getByType(SourceSetContainer.class);
        sourceSets.configureEach(set -> {
            final ClassTokenReplacerExtension extension = set.getExtensions().create(ClassTokenReplacerExtension.class, "classTokenReplacer", ClassTokenReplacerExtensionImpl.class, project.getObjects());

            final TaskProvider<ReplaceTokensTask> replaceTokensTaskProvider = project.getTasks().register(set.getTaskName("replace", "tokens"), ReplaceTokensTask.class, task -> {
                task.getClassesDirs().from(set.getOutput().getClassesDirs());
                task.getProperties().set(extension.getProperties());
                task.getReplaceInPlace().set(extension.getReplaceInPlace());
                task.getOutputDir().set(project.getLayout().getBuildDirectory().dir("classTokenReplacer/" + set.getName()).get().getAsFile());
            });
            final ReplaceTokensTask replaceTokensTask = replaceTokensTaskProvider.get();

            project.afterEvaluate(p -> {
                if (!extension.getReplaceInPlace().get()) {
                    final List<Jar> jarTasks = new ArrayList<>();
                    final Jar jarTask = (Jar) p.getTasks().findByName(set.getJarTaskName());
                    if (jarTask != null && jarTask.isEnabled()) {
                        jarTasks.add(jarTask);
                    }
                    final Jar shadowJarTask = (Jar) p.getTasks().findByName(set.getTaskName("shadow", "jar"));
                    if (shadowJarTask != null && shadowJarTask.isEnabled()) {
                        jarTasks.add(shadowJarTask);
                    }
                    for (Jar jar : jarTasks) {
                        final Directory replacedClassesDir = replaceTokensTask.getOutputDir().get();
                        jar.dependsOn(replaceTokensTask);
                        jar.from(replacedClassesDir);
                        jar.exclude(fileTreeElement -> {
                            final File modifiedFile = fileTreeElement.getRelativePath().getFile(replacedClassesDir.getAsFile());
                            if (modifiedFile.equals(fileTreeElement.getFile())) {
                                return false;
                            }
                            return modifiedFile.isFile();
                        });
                    }
                } else {
                    final Task classesTask = p.getTasks().findByName(set.getClassesTaskName());
                    if (classesTask != null) {
                        classesTask.finalizedBy(replaceTokensTask);
                    }
                }
            });
        });
    }

}
