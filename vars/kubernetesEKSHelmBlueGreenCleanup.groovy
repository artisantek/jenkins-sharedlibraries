def call(String helmChartName, String kubernetesNamespace = 'prod', String chartPath = 'helm') {
    sh """
        set -e
        VALUES_JSON=\$(helm get values ${helmChartName} -n ${kubernetesNamespace} -o json)

        ACTIVE_SLOT=\$(echo "\$VALUES_JSON" | python3 -c 'import sys,json; d=json.load(sys.stdin) or {}; print((d.get("blueGreen") or {}).get("activeSlot") or "blue")')
        INACTIVE_SLOT=\$([ "\$ACTIVE_SLOT" = "blue" ] && echo "green" || echo "blue")
        INACTIVE_REPLICAS=\$(echo "\$VALUES_JSON" | python3 -c "import sys,json; d=json.load(sys.stdin) or {}; r=(((d.get('blueGreen') or {}).get('slots') or {}).get('\$INACTIVE_SLOT') or {}).get('replicas'); print(0 if r is None else r)")

        if [ "\$INACTIVE_REPLICAS" -le 0 ]; then
            echo "Inactive slot '\$INACTIVE_SLOT' is already scaled to 0."
            exit 0
        fi

        echo "Scaling down inactive slot '\$INACTIVE_SLOT' for ${helmChartName} (activeSlot=\$ACTIVE_SLOT)"
        helm upgrade ${helmChartName} ${chartPath} \\
            --namespace ${kubernetesNamespace} \\
            --reuse-values \\
            --set blueGreen.slots.\$INACTIVE_SLOT.replicas=0 \\
            --wait --timeout 5m
    """
}
