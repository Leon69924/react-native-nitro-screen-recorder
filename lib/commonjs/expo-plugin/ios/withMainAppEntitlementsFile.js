"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.withMainAppEntitlementsFile = void 0;
const config_plugins_1 = require("@expo/config-plugins");
const ScreenRecorderLog_1 = require("../support/ScreenRecorderLog");
const getNormalizedString = (value) => {
    return typeof value === 'string' ? value.replace(/"/g, '') : undefined;
};
const getChildReferenceKey = (child) => {
    if (typeof child === 'string') {
        return child;
    }
    const isChildObject = typeof child === 'object' && child !== null;
    if (!isChildObject) {
        return undefined;
    }
    return typeof child.value === 'string'
        ? child.value
        : undefined;
};
const getMainAppEntitlementsPath = (xcodeProject, fallbackGroupName, fallbackEntitlementsFileName) => {
    const configurations = xcodeProject.pbxXCBuildConfigurationSection();
    for (const key in configurations) {
        const config = configurations[key];
        const buildSettings = config.buildSettings;
        if (!buildSettings) {
            continue;
        }
        const productName = getNormalizedString(buildSettings.PRODUCT_NAME);
        const isExtensionProduct = !!productName &&
            (productName.includes('Extension') || productName.includes('Widget'));
        if (isExtensionProduct) {
            continue;
        }
        const codeSignEntitlements = getNormalizedString(buildSettings.CODE_SIGN_ENTITLEMENTS);
        if (codeSignEntitlements) {
            return codeSignEntitlements;
        }
    }
    return `${fallbackGroupName}/${fallbackEntitlementsFileName}`;
};
/**
 * Add the main app's entitlements file to the Xcode project navigator
 * This ensures the .entitlements file is visible in Xcode's file tree
 */
const withMainAppEntitlementsFile = (config) => {
    return (0, config_plugins_1.withXcodeProject)(config, (newConfig) => {
        var _a, _b;
        const xcodeProject = newConfig.modResults;
        const projectName = newConfig.name;
        const files = xcodeProject.hash.project.objects.PBXFileReference;
        const groups = xcodeProject.hash.project.objects.PBXGroup;
        let mainAppGroupKey = null;
        let mainAppGroupName = null;
        ScreenRecorderLog_1.ScreenRecorderLog.log('Available groups:');
        for (const key in groups) {
            const group = groups[key];
            if (group && group.name) {
                ScreenRecorderLog_1.ScreenRecorderLog.log(`  - ${group.name} (key: ${key})`);
            }
        }
        const normalizedProjectName = projectName.replace(/\s/g, '');
        const searchNames = [
            projectName,
            normalizedProjectName,
            `${projectName}/`,
            `${normalizedProjectName}/`,
        ];
        for (const searchName of searchNames) {
            for (const key in groups) {
                const group = groups[key];
                const groupName = getNormalizedString(group === null || group === void 0 ? void 0 : group.name);
                const groupPath = getNormalizedString(group === null || group === void 0 ? void 0 : group.path);
                const hasMatchedGroup = groupName === searchName || groupPath === searchName;
                if (group && hasMatchedGroup) {
                    mainAppGroupKey = key;
                    mainAppGroupName = (_a = groupPath !== null && groupPath !== void 0 ? groupPath : groupName) !== null && _a !== void 0 ? _a : null;
                    ScreenRecorderLog_1.ScreenRecorderLog.log(`Found main app group with name: ${searchName}`);
                    break;
                }
            }
            if (mainAppGroupKey)
                break;
        }
        // If still not found, try to find the group that contains AppDelegate or main source files
        if (!mainAppGroupKey) {
            ScreenRecorderLog_1.ScreenRecorderLog.log('Trying to find main app group by looking for AppDelegate...');
            for (const key in groups) {
                const group = groups[key];
                if (group && group.children) {
                    const hasMainAppFiles = group.children.some((childKey) => {
                        var _a, _b, _c;
                        const childReferenceKey = getChildReferenceKey(childKey);
                        const isChildReferenceKeyUndefined = typeof childReferenceKey === 'undefined';
                        if (isChildReferenceKeyUndefined) {
                            return false;
                        }
                        const file = files[childReferenceKey];
                        return (file &&
                            (((_a = file.path) === null || _a === void 0 ? void 0 : _a.includes('AppDelegate')) ||
                                ((_b = file.path) === null || _b === void 0 ? void 0 : _b.includes('Info.plist')) ||
                                ((_c = file.name) === null || _c === void 0 ? void 0 : _c.includes('AppDelegate'))));
                    });
                    if (hasMainAppFiles) {
                        mainAppGroupKey = key;
                        const groupName = getNormalizedString(group.name);
                        const groupPath = getNormalizedString(group.path);
                        mainAppGroupName = (_b = groupPath !== null && groupPath !== void 0 ? groupPath : groupName) !== null && _b !== void 0 ? _b : null;
                        ScreenRecorderLog_1.ScreenRecorderLog.log(`Found main app group by AppDelegate: ${group.name || 'unnamed'}`);
                        break;
                    }
                }
            }
        }
        if (!mainAppGroupKey) {
            ScreenRecorderLog_1.ScreenRecorderLog.log(`Could not find main app group for ${projectName}. Available groups logged above.`);
            return newConfig;
        }
        const resolvedMainAppGroupName = mainAppGroupName !== null && mainAppGroupName !== void 0 ? mainAppGroupName : normalizedProjectName;
        const entitlementsFileName = `${resolvedMainAppGroupName}.entitlements`;
        const entitlementsPath = getMainAppEntitlementsPath(xcodeProject, resolvedMainAppGroupName, entitlementsFileName);
        const entitlementsFileExists = Object.values(files).some((file) => {
            const filePath = getNormalizedString(file === null || file === void 0 ? void 0 : file.path);
            const fileName = getNormalizedString(file === null || file === void 0 ? void 0 : file.name);
            return (filePath === entitlementsPath ||
                filePath === entitlementsFileName ||
                fileName === entitlementsFileName);
        });
        if (entitlementsFileExists) {
            ScreenRecorderLog_1.ScreenRecorderLog.log(`${entitlementsFileName} already exists in project. Skipping...`);
            return newConfig;
        }
        try {
            const fileRef = xcodeProject.addFile(entitlementsPath, mainAppGroupKey, {
                lastKnownFileType: 'text.plist.entitlements',
                defaultEncoding: 4,
                target: undefined,
            });
            if (fileRef) {
                ScreenRecorderLog_1.ScreenRecorderLog.log(`Successfully added ${entitlementsFileName} to Xcode project navigator`);
            }
        }
        catch (error) {
            ScreenRecorderLog_1.ScreenRecorderLog.log(`Error adding entitlements file to project: ${error}`);
        }
        return newConfig;
    });
};
exports.withMainAppEntitlementsFile = withMainAppEntitlementsFile;
