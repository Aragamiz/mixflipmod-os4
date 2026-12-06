import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.builder.Label;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction10x;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction11x;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21t;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.DexFile;
import com.android.tools.smali.dexlib2.iface.Field;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MethodImplementation;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableField;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference;
import com.android.tools.smali.dexlib2.immutable.value.ImmutableStringEncodedValue;
import com.android.tools.smali.dexlib2.writer.io.FileDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 使用 dexlib2 在 cn.zeldati.mixflipmod 原包 classes.dex 中注入两处轻量回调：
 * 1. MainActivity.onCreate(Bundle) 开头 -> ExtraPrefsUI.onMainActivityCreate(this)
 * 2. ix1.d(..., SharedPreferences, ...) 开头 -> ExtraPrefsUI.ensureDefaults(sp)
 */
public final class DexPatcher {

    private static final String TARGET_VER = "1.5.5";
    private static final String ORIG_PKG = "cn.zeldati.mixflipmod";
    private static final String TARGET_PKG = "io.github.aragamiz.mixflipmod_os4";

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: DexPatcher <in.dex> <out.dex>");
            System.exit(1);
        }
        File inFile = new File(args[0]);
        File outFile = new File(args[1]);
        DexFile dexFile = DexFileFactory.loadDexFile(inFile, Opcodes.forApi(33));

        boolean patchedMain = false;
        boolean patchedIx1 = false;
        boolean patchedVg1 = false;
        int replacedVer = 0;
        int replacedPkg = 0;

        DexPool pool = new DexPool(Opcodes.forApi(33));
        for (ClassDef cd : dexFile.getClasses()) {
            String type = cd.getType();
            boolean classModified = false;

            List<Field> newFields = new ArrayList<>();
            for (Field f : cd.getFields()) {
                if (f.getInitialValue() instanceof StringEncodedValue) {
                    String val = ((StringEncodedValue) f.getInitialValue()).getValue();
                    if ("1.0.8-flip2".equals(val)) {
                        newFields.add(new ImmutableField(
                                f.getDefiningClass(), f.getName(), f.getType(), f.getAccessFlags(),
                                new ImmutableStringEncodedValue(TARGET_VER),
                                f.getAnnotations(), f.getHiddenApiRestrictions()));
                        classModified = true;
                        replacedVer++;
                        continue;
                    } else if (ORIG_PKG.equals(val)) {
                        newFields.add(new ImmutableField(
                                f.getDefiningClass(), f.getName(), f.getType(), f.getAccessFlags(),
                                new ImmutableStringEncodedValue(TARGET_PKG),
                                f.getAnnotations(), f.getHiddenApiRestrictions()));
                        classModified = true;
                        replacedPkg++;
                        continue;
                    }
                }
                newFields.add(f);
            }

            List<Method> newMethods = new ArrayList<>();
            for (Method m : cd.getMethods()) {
                MethodImplementation impl = m.getImplementation();
                if (impl != null && "Lcom/parallelc/mixflipmod/ui/MainActivity;".equals(type)
                        && "onCreate".equals(m.getName())) {
                    int p0 = impl.getRegisterCount() - 2; // this, Bundle
                    MutableMethodImplementation mut = new MutableMethodImplementation(impl);
                    ImmutableMethodReference ref = new ImmutableMethodReference(
                            "Lcom/collasong/flipextra/ExtraPrefsUI;",
                            "onMainActivityCreate",
                            Collections.singletonList("Landroid/app/Activity;"),
                            "V"
                    );
                    mut.addInstruction(0, new BuilderInstruction3rc(
                            Opcode.INVOKE_STATIC_RANGE, p0, 1, ref));
                    patchedMain = true;
                    classModified = true;
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(),
                            m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                            m.getHiddenApiRestrictions(), mut));
                } else if (impl != null && "Lix1;".equals(type) && "d".equals(m.getName())
                        && m.getParameterTypes().size() == 5
                        && "Landroid/content/SharedPreferences;".equals(
                                m.getParameterTypes().get(1).toString())) {
                    int p1 = impl.getRegisterCount() - 4; // 5 static args -> p0..p4
                    MutableMethodImplementation mut = new MutableMethodImplementation(impl);
                    ImmutableMethodReference ref = new ImmutableMethodReference(
                            "Lcom/collasong/flipextra/ExtraPrefsUI;",
                            "ensureDefaults",
                            Collections.singletonList("Landroid/content/SharedPreferences;"),
                            "V"
                    );
                    mut.addInstruction(0, new BuilderInstruction3rc(
                            Opcode.INVOKE_STATIC_RANGE, p1, 1, ref));
                    patchedIx1 = true;
                    classModified = true;
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(),
                            m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                            m.getHiddenApiRestrictions(), mut));
                } else if (impl != null && "Lr7;".equals(type) && "a".equals(m.getName())
                        && m.getParameterTypes().isEmpty()) {
                    int p0 = impl.getRegisterCount() - 1; // this
                    MutableMethodImplementation mut = new MutableMethodImplementation(impl);
                    Label normalLabel = mut.newLabelForIndex(0);
                    ImmutableMethodReference ref = new ImmutableMethodReference(
                            "Lcom/collasong/flipextra/ExtraPrefsUI;",
                            "tryHandleVirtualMenuClick",
                            Collections.singletonList("Ljava/lang/Object;"),
                            "Ljava/lang/Object;"
                    );
                    mut.addInstruction(0, new BuilderInstruction3rc(
                            Opcode.INVOKE_STATIC_RANGE, p0, 1, ref));
                    mut.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 0));
                    mut.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, normalLabel));
                    mut.addInstruction(3, new BuilderInstruction11x(Opcode.RETURN_OBJECT, 0));
                    classModified = true;
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(),
                            m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                            m.getHiddenApiRestrictions(), mut));
                } else if (impl != null && "Lmc0;".equals(type) && "e".equals(m.getName())
                        && m.getParameterTypes().size() == 4
                        && "Ljava/lang/String;".equals(m.getParameterTypes().get(0).toString())) {
                    int p0 = impl.getRegisterCount() - 4; // str, n40, u50, int
                    MutableMethodImplementation mut = new MutableMethodImplementation(impl);
                    Label normalLabel = mut.newLabelForIndex(0);
                    ImmutableMethodReference ref = new ImmutableMethodReference(
                            "Lcom/collasong/flipextra/ExtraPrefsUI;",
                            "tryRenderVirtualMenuRow",
                            java.util.Arrays.asList("Ljava/lang/String;", "Ljava/lang/Object;", "Ljava/lang/Object;", "I"),
                            "Z"
                    );
                    mut.addInstruction(0, new BuilderInstruction3rc(
                            Opcode.INVOKE_STATIC_RANGE, p0, 4, ref));
                    mut.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT, 0));
                    mut.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, normalLabel));
                    mut.addInstruction(3, new BuilderInstruction10x(Opcode.RETURN_VOID));
                    classModified = true;
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(),
                            m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                            m.getHiddenApiRestrictions(), mut));
                } else if (impl != null && "Lc0;".equals(type) && "i".equals(m.getName())
                        && m.getParameterTypes().size() == 1
                        && "Ljava/lang/Object;".equals(m.getParameterTypes().get(0).toString())) {
                    int p1 = impl.getRegisterCount() - 1; // this, obj
                    MutableMethodImplementation mut = new MutableMethodImplementation(impl);
                    Label normalLabel = mut.newLabelForIndex(0);
                    ImmutableMethodReference ref = new ImmutableMethodReference(
                            "Lcom/collasong/flipextra/ExtraPrefsUI;",
                            "checkVirtualMenu",
                            Collections.singletonList("Ljava/lang/Object;"),
                            "Ljava/lang/Boolean;"
                    );
                    mut.addInstruction(0, new BuilderInstruction3rc(
                            Opcode.INVOKE_STATIC_RANGE, p1, 1, ref));
                    mut.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, 0));
                    mut.addInstruction(2, new BuilderInstruction21t(Opcode.IF_EQZ, 0, normalLabel));
                    mut.addInstruction(3, new BuilderInstruction11x(Opcode.RETURN_OBJECT, 0));
                    classModified = true;
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(),
                            m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                            m.getHiddenApiRestrictions(), mut));
                } else if (impl != null && "Lvg1;".equals(type) && "j".equals(m.getName())
                        && m.getParameterTypes().size() == 2
                        && "Ljava/util/List;".equals(m.getParameterTypes().get(1).toString())) {
                    int p1 = impl.getRegisterCount() - 1; // 2 static args: p0=bx1, p1=List
                    MutableMethodImplementation mut = new MutableMethodImplementation(impl);
                    ImmutableMethodReference ref = new ImmutableMethodReference(
                            "Lcom/collasong/flipextra/ExtraPrefsUI;",
                            "filterScopePackages",
                            Collections.singletonList("Ljava/util/List;"),
                            "Ljava/util/List;"
                    );
                    mut.addInstruction(0, new BuilderInstruction3rc(
                            Opcode.INVOKE_STATIC_RANGE, p1, 1, ref));
                    mut.addInstruction(1, new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT, p1));
                    patchedVg1 = true;
                    classModified = true;
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(),
                            m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                            m.getHiddenApiRestrictions(), mut));
                } else if (impl != null) {
                    boolean methodMod = false;
                    MutableMethodImplementation mut = null;
                    int idx = 0;
                    for (Instruction inst : impl.getInstructions()) {
                        if (inst instanceof ReferenceInstruction
                                && ((ReferenceInstruction) inst).getReference() instanceof StringReference) {
                            String s = ((StringReference) ((ReferenceInstruction) inst).getReference()).getString();
                            if ("1.0.8-flip2".equals(s) && inst.getOpcode() == Opcode.CONST_STRING) {
                                if (mut == null) {
                                    mut = new MutableMethodImplementation(impl);
                                }
                                int reg = ((com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction) inst).getRegisterA();
                                mut.replaceInstruction(idx, new BuilderInstruction21c(
                                        Opcode.CONST_STRING, reg, new ImmutableStringReference(TARGET_VER)));
                                methodMod = true;
                                replacedVer++;
                            } else if (ORIG_PKG.equals(s) && inst.getOpcode() == Opcode.CONST_STRING) {
                                if (mut == null) {
                                    mut = new MutableMethodImplementation(impl);
                                }
                                int reg = ((com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction) inst).getRegisterA();
                                mut.replaceInstruction(idx, new BuilderInstruction21c(
                                        Opcode.CONST_STRING, reg, new ImmutableStringReference(TARGET_PKG)));
                                methodMod = true;
                                replacedPkg++;
                            }
                        }
                        idx++;
                    }
                    if (methodMod) {
                        classModified = true;
                        newMethods.add(new ImmutableMethod(
                                m.getDefiningClass(), m.getName(), m.getParameters(),
                                m.getReturnType(), m.getAccessFlags(), m.getAnnotations(),
                                m.getHiddenApiRestrictions(), mut));
                    } else {
                        newMethods.add(m);
                    }
                } else {
                    newMethods.add(m);
                }
            }

            if (classModified) {
                cd = new ImmutableClassDef(
                        cd.getType(), cd.getAccessFlags(), cd.getSuperclass(),
                        cd.getInterfaces(), cd.getSourceFile(), cd.getAnnotations(),
                        newFields, newMethods);
            }
            pool.internClass(cd);
        }

        if (!patchedMain || !patchedIx1 || !patchedVg1) {
            throw new IllegalStateException("Patch incomplete: main=" + patchedMain
                    + " ix1=" + patchedIx1 + " vg1=" + patchedVg1);
        }
        pool.writeTo(new FileDataStore(outFile));
        System.out.println("DEX_PATCH_OK: MainActivity.onCreate + ix1.d (verStrings=" + replacedVer + ", pkgStrings=" + replacedPkg + ")");
    }
}
