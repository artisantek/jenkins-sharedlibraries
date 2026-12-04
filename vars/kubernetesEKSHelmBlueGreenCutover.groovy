def call(String helmChartName, String kubernetesNamespace = 'prod', String action = 'cutover', String chartPath = 'helm', String targetSlot = 'auto') {
    if (action == 'rollback') {
        sh "helm rollback ${helmChartName} -n ${kubernetesNamespace} --wait --timeout 5m"
        return
    }

    def normalizedTargetSlot = (targetSlot ?: 'auto').trim().toLowerCase()
    if (!(normalizedTargetSlot in ['auto', 'blue', 'green'])) {
        error("Invalid targetSlot '${targetSlot}'. Expected one of: auto, blue, green.")
    }

    sh """
        set -e
        VALUES_JSON=\$(helm get values ${helmChartName} -n ${kubernetesNamespace} -o json)

        ACTIVE_SLOT=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; print((d.get("blueGreen") or {}).get("activeSlot") or "blue")')
        if [ "${normalizedTargetSlot}" = "auto" ]; then
            TARGET_SLOT=\$([ "\$ACTIVE_SLOT" = "blue" ] && echo "green" || echo "blue")
        else
            TARGET_SLOT="${normalizedTargetSlot}"
        fi

        if [ "\$ACTIVE_SLOT" = "\$TARGET_SLOT" ]; then
            echo "${helmChartName} is already on activeSlot='\$ACTIVE_SLOT'; skipping cutover."
            exit 0
        fi

        TARGET_TAG=\$(echo "\$VALUES_JSON" | python3 -c "import sys,json; d=json.load(sys.stdin) or {}; print((((d.get('blueGreen') or {}).get('slots') or {}).get('\$TARGET_SLOT') or {}).get('imageTag') or '')")
        TARGET_REPLICAS=\$(echo "\$VALUES_JSON" | python3 -c "import sys,json; d=json.load(sys.stdin) or {}; r=(((d.get('blueGreen') or {}).get('slots') or {}).get('\$TARGET_SLOT') or {}).get('replicas'); print(0 if r is None else r)")

        if [ -z "\$TARGET_TAG" ] || [ "\$TARGET_REPLICAS" -le 0 ]; then
            echo "Cannot cut over: slot '\$TARGET_SLOT' has imageTag='\$TARGET_TAG', replicas=\$TARGET_REPLICAS" >&2
            exit 1
        fi

        echo "Cutting over ${helmChartName} from \$ACTIVE_SLOT -> \$TARGET_SLOT (tag: \$TARGET_TAG)"
        helm upgrade ${helmChartName} ${chartPath} \\
            --namespace ${kubernetesNamespace} \\
            --reuse-values \\
            --set blueGreen.activeSlot="\$TARGET_SLOT" \\
            --wait --timeout 5m

        NEW_ACTIVE_SLOT=\$(helm get values ${helmChartName} -n ${kubernetesNamespace} -o json | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; print((d.get("blueGreen") or {}).get("activeSlot") or "")')
        echo "Verified ${helmChartName} activeSlot='\$NEW_ACTIVE_SLOT'"
    """
}
